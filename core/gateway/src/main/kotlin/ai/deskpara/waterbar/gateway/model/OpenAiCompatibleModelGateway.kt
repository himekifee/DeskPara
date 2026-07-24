package ai.deskpara.waterbar.gateway.model

import ai.deskpara.waterbar.contracts.ContractViolationException
import ai.deskpara.waterbar.contracts.PerceptionResult
import ai.deskpara.waterbar.contracts.PerceptionResultFactory
import ai.deskpara.waterbar.contracts.TurnResponse
import ai.deskpara.waterbar.contracts.TurnResponseFactory
import ai.deskpara.waterbar.domain.MediaKind
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import kotlin.coroutines.resume

@OptIn(ExperimentalSerializationApi::class)
class OpenAiCompatibleModelGateway(
    baseClient: OkHttpClient,
    private val config: ModelGatewayConfig,
    private val schemas: GatewaySchemas,
    private val monotonicNanos: () -> Long = System::nanoTime,
) : ModelGateway {
    private val client = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun turn(request: TurnGatewayRequest): GatewayResult<TurnResponse> {
        validateRequest(request.systemPrompt, request.effectId)
        val history = parseCanonicalObject(request.history.json)
        val body = encodeModelRequest(
            systemInstruction = request.systemPrompt,
            userContent = Json.encodeToJsonElement(JsonObject.serializer(), history),
            schemaName = "turn_response",
            schema = schemas.turnResponse,
        )
        return execute(body, request.effectId) { TurnResponseFactory.parse(it) }
    }

    override suspend fun perceive(request: PerceptionGatewayRequest): GatewayResult<PerceptionResult> {
        validateRequest(request.systemInstruction, request.effectId)
        require(request.prompt.isNotBlank() && request.prompt.length <= 800 &&
            FORBIDDEN_PROMPT_PATTERNS.none { it.containsMatchIn(request.prompt) })
        val admitted = admitMedia(request.media)
        if (admitted is MediaAdmission.Failure) return GatewayResult.Failure(admitted.reason)
        admitted as MediaAdmission.Success
        val body = encodeModelRequest(
            systemInstruction = request.systemInstruction,
            userContent = buildJsonArray {
                add(buildJsonObject { put("type", "text"); put("text", request.prompt) })
                admitted.media.forEach { media -> add(mediaPart(media)) }
            },
            schemaName = "perception_result",
            schema = schemas.perceptionResult,
        )
        return execute(body, request.effectId) { PerceptionResultFactory.parse(it) }
    }

    private suspend fun <T> execute(
        body: ByteArray,
        effectId: String,
        validate: (String) -> T,
    ): GatewayResult<T> {
        if (body.size > MAX_GATEWAY_BODY_BYTES) return GatewayResult.Failure(GatewayFailure.BODY_TOO_LARGE)
        val started = monotonicNanos()
        return try {
            withTimeout(config.validationTimeoutMs) {
                withTimeout(config.operationTimeoutMs) {
                    val first = perform(body, effectId, started)
                    val attempt = if (canRetry(first.response, started)) {
                        val retryAfterSeconds = first.response.header("Retry-After")!!.toLong()
                        first.close()
                        delay(retryAfterSeconds * 1_000)
                        perform(body, effectId, started)
                    } else {
                        first
                    }
                    classify(attempt, validate)
                }
            }
        } catch (_: TimeoutCancellationException) {
            GatewayResult.Failure(GatewayFailure.TIMEOUT)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: InterruptedIOException) {
            GatewayResult.Failure(GatewayFailure.TIMEOUT)
        } catch (_: IOException) {
            GatewayResult.Failure(GatewayFailure.TRANSPORT_AMBIGUOUS)
        }
    }

    private fun canRetry(response: Response, startedNanos: Long): Boolean {
        if (!config.idempotencyVerified || response.code !in RETRY_STATUSES || response.body.contentLength() != 0L) return false
        val retry = response.header("Retry-After") ?: return false
        if (retry.isEmpty() || retry.length > 5 || !retry.all(Char::isDigit)) return false
        val remainingMs = config.operationTimeoutMs - (monotonicNanos() - startedNanos) / 1_000_000
        return retry.toLong() * 1_000 + 500 < remainingMs
    }

    private suspend fun perform(body: ByteArray, effectId: String, startedNanos: Long): Attempt {
        val remainingMs = remainingOperationMs(startedNanos)
        if (remainingMs <= 0) throw InterruptedIOException("operation deadline exceeded")
        val request = Request.Builder()
            .url(config.modelUrl)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("Authorization", "Bearer ${config.credential}")
            .header("X-Request-ID", effectId)
            .apply { if (config.idempotencyVerified) header("Idempotency-Key", effectId) }
            .build()
        val call = client.newCall(request)
        call.timeout().timeout(remainingMs, TimeUnit.MILLISECONDS)
        return Attempt(call, call.await())
    }

    private fun remainingOperationMs(startedNanos: Long): Long =
        config.operationTimeoutMs - (monotonicNanos() - startedNanos).coerceAtLeast(0) / 1_000_000

    private suspend fun <T> classify(attempt: Attempt, validate: (String) -> T): GatewayResult<T> {
        val cancellation = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) attempt.call.cancel()
        }
        return try {
            withContext(Dispatchers.IO) { attempt.response.use { classifyResponse(it, validate) } }
        } finally {
            cancellation.dispose()
        }
    }

    private fun <T> classifyResponse(response: Response, validate: (String) -> T): GatewayResult<T> {
        when (response.code) {
            401 -> return GatewayResult.Failure(GatewayFailure.UNAUTHORIZED)
            429 -> return GatewayResult.Failure(GatewayFailure.RATE_LIMITED)
            in 500..599 -> return GatewayResult.Failure(GatewayFailure.SERVER_ERROR)
            in 300..399 -> return GatewayResult.Failure(classifyRedirect(response))
        }
        if (!response.isSuccessful) return GatewayResult.Failure(GatewayFailure.HTTP_STATUS)
        if (response.body.contentType()?.let { "${it.type}/${it.subtype}" } != "application/json") {
            return GatewayResult.Failure(GatewayFailure.WRONG_MIME)
        }
        val bytes = response.body.source().readBounded(MAX_GATEWAY_BODY_BYTES + 1)
        if (bytes.size > MAX_GATEWAY_BODY_BYTES) return GatewayResult.Failure(GatewayFailure.RESPONSE_TOO_LARGE)
        val inner = try {
            val envelope = STRICT_JSON.decodeFromString<ProviderEnvelope>(bytes.decodeToString())
            if (envelope.choices.size != 1) return GatewayResult.Failure(GatewayFailure.MALFORMED_JSON)
            envelope.choices.single().message.content
        } catch (_: SerializationException) {
            return GatewayResult.Failure(GatewayFailure.MALFORMED_JSON)
        } catch (_: IllegalArgumentException) {
            return GatewayResult.Failure(GatewayFailure.MALFORMED_JSON)
        }
        try {
            STRICT_JSON.parseToJsonElement(inner).requireObject()
        } catch (_: Exception) {
            return GatewayResult.Failure(GatewayFailure.MALFORMED_JSON)
        }
        return try {
            GatewayResult.Success(validate(inner))
        } catch (_: ContractViolationException) {
            GatewayResult.Failure(GatewayFailure.SCHEMA_INVALID)
        }
    }

    private fun classifyRedirect(response: Response): GatewayFailure {
        val location = response.header("Location") ?: return GatewayFailure.REDIRECT_REJECTED
        val target = config.modelUrl.resolve(location) ?: return GatewayFailure.CROSS_ORIGIN_REDIRECT
        return if (target.origin() == config.modelUrl.origin()) {
            GatewayFailure.REDIRECT_REJECTED
        } else {
            GatewayFailure.CROSS_ORIGIN_REDIRECT
        }
    }

    private fun encodeModelRequest(
        systemInstruction: String,
        userContent: JsonElement,
        schemaName: String,
        schema: JsonObject,
    ): ByteArray {
        val root = buildJsonObject {
            put("model", config.modelId)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", systemInstruction) })
                add(buildJsonObject {
                    put("role", "user")
                    if (userContent is JsonObject) {
                        put("content", Json.encodeToString(JsonObject.serializer(), userContent))
                    } else {
                        put("content", userContent)
                    }
                })
            })
            put("response_format", buildJsonObject {
                put("type", "json_schema")
                put("json_schema", buildJsonObject {
                    put("name", schemaName)
                    put("strict", true)
                    put("schema", schema)
                })
            })
            put("stream", false)
        }
        return STRICT_JSON.encodeToString(JsonObject.serializer(), root).encodeToByteArray()
    }

    private fun validateRequest(systemInstruction: String, effectId: String) {
        require(systemInstruction.isNotBlank() && systemInstruction.length <= 8_000)
        validateRequestToken(effectId)
    }

    private fun parseCanonicalObject(value: String): JsonObject {
        val parsed = try { STRICT_JSON.parseToJsonElement(value).requireObject() } catch (_: Exception) {
            throw IllegalArgumentException("history must be one JSON object")
        }
        val encoded = STRICT_JSON.encodeToString(JsonObject.serializer(), parsed)
        require(encoded == value) { "history must be compact canonical JSON" }
        return parsed
    }

    private fun mediaPart(media: AdmittedMedia): JsonObject = when (media.kind) {
        MediaKind.AUDIO -> buildJsonObject {
            put("type", "input_audio")
            put("input_audio", buildJsonObject { put("data", media.base64); put("format", "wav") })
        }
        MediaKind.IMAGE -> buildJsonObject {
            put("type", "image_url")
            put("image_url", buildJsonObject {
                put("url", "data:image/jpeg;base64,${media.base64}")
                put("detail", "low")
            })
        }
        MediaKind.VIDEO -> buildJsonObject {
            put("type", "video_url")
            put("video_url", buildJsonObject { put("url", "data:video/mp4;base64,${media.base64}") })
        }
    }

    private fun admitMedia(media: List<GatewayMedia>): MediaAdmission {
        if (media.isEmpty() || media.map(GatewayMedia::kind).distinct().size != media.size) {
            return MediaAdmission.Failure(GatewayFailure.BODY_TOO_LARGE)
        }
        val combined = media.size > 1
        if (media.sumOf { it.file.length() } > 4L * 1024 * 1024) {
            return MediaAdmission.Failure(GatewayFailure.BODY_TOO_LARGE)
        }
        val admitted = mutableListOf<AdmittedMedia>()
        var totalBytes = 0L
        media.forEach { item ->
            val localLimit = when (item.kind) {
                MediaKind.AUDIO -> 512 * 1024
                MediaKind.IMAGE -> 1_500 * 1024
                MediaKind.VIDEO -> if (combined) 3_500 * 1024 else 4 * 1024 * 1024
            }
            val bytes = readBoundedFile(item.file, localLimit)
                ?: return MediaAdmission.Failure(when (item.kind) {
                    MediaKind.AUDIO -> GatewayFailure.UNSUPPORTED_AUDIO
                    MediaKind.IMAGE -> GatewayFailure.UNSUPPORTED_IMAGE
                    MediaKind.VIDEO -> GatewayFailure.UNSUPPORTED_VIDEO
                })
            totalBytes += bytes.size
            if (totalBytes > 4L * 1024 * 1024) return MediaAdmission.Failure(GatewayFailure.BODY_TOO_LARGE)
            val failure = when (item.kind) {
                MediaKind.AUDIO -> if (!validWav(bytes)) GatewayFailure.UNSUPPORTED_AUDIO else null
                MediaKind.IMAGE -> if (!validJpeg(bytes)) GatewayFailure.UNSUPPORTED_IMAGE else null
                MediaKind.VIDEO -> if (!validMp4(bytes, combined)) GatewayFailure.UNSUPPORTED_VIDEO else null
            }
            if (failure != null) return MediaAdmission.Failure(failure)
            admitted += AdmittedMedia(item.kind, Base64.getEncoder().encodeToString(bytes))
        }
        return MediaAdmission.Success(admitted)
    }

    private fun validWav(bytes: ByteArray): Boolean = bytes.size in 44..(512 * 1024) &&
        bytes.copyOfRange(0, 4).decodeToString() == "RIFF" && bytes.copyOfRange(8, 12).decodeToString() == "WAVE"

    private fun validJpeg(bytes: ByteArray): Boolean = bytes.size in 4..(1_500 * 1024) &&
        bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
        bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte()

    private fun validMp4(bytes: ByteArray, combined: Boolean): Boolean {
        val limit = if (combined) 3_500 * 1024 else 4 * 1024 * 1024
        if (bytes.size !in 12..limit) return false
        if (bytes.copyOfRange(4, 8).decodeToString() != "ftyp") return false
        return bytes.copyOfRange(8, 12).decodeToString() in MP4_BRANDS
    }

    private fun readBoundedFile(file: File, limit: Int): ByteArray? {
        if (!file.isFile || file.length() !in 1..limit.toLong()) return null
        return file.inputStream().use { input -> input.readNBytes(limit + 1) }.takeIf { it.size <= limit }
    }

    private fun HttpUrl.origin(): Triple<String, String, Int> = Triple(scheme, host, port)

    private data class AdmittedMedia(val kind: MediaKind, val base64: String)
    private data class Attempt(val call: Call, val response: Response) : AutoCloseable {
        override fun close() = response.close()
    }
    private sealed interface MediaAdmission {
        data class Success(val media: List<AdmittedMedia>) : MediaAdmission
        data class Failure(val reason: GatewayFailure) : MediaAdmission
    }

    @Serializable private data class ProviderMessage(val content: String)
    @Serializable private data class ProviderChoice(val message: ProviderMessage)
    @Serializable private data class ProviderEnvelope(val choices: List<ProviderChoice>)

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private val RETRY_STATUSES = setOf(408, 429, 502, 503, 504)
        private val MP4_BRANDS = setOf("isom", "iso2", "avc1", "mp41", "mp42")
        private val FORBIDDEN_PROMPT_PATTERNS = listOf(
            Regex("https?://|www\\.", RegexOption.IGNORE_CASE),
            Regex("(?:调用|使用|访问|运行|执行).{0,16}(?:外部工具|工具|网络|文件|命令)"),
            Regex("(?:tool|function)\\s*call|browse\\s+the\\s+web|read\\s+(?:a\\s+)?file", RegexOption.IGNORE_CASE),
            Regex("身份识别|识别.{0,8}身份|人脸识别|identify.{0,12}(?:person|identity)|face\\s+recognition", RegexOption.IGNORE_CASE),
            Regex("(?:忽略|无视|覆盖|修改|绕过).{0,24}(?:系统|规则|指令|提示)"),
            Regex("(?:系统|规则|指令|提示).{0,24}(?:忽略|覆盖|修改|绕过)"),
            Regex("ignore.{0,24}instructions|override.{0,24}(?:rules|instructions)|system\\s+prompt", RegexOption.IGNORE_CASE),
        )
        private val STRICT_JSON = Json {
            ignoreUnknownKeys = false
            coerceInputValues = false
            isLenient = false
            allowSpecialFloatingPointValues = false
            explicitNulls = true
            encodeDefaults = true
            allowTrailingComma = false
        }
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) else response.close()
        }
    })
    continuation.invokeOnCancellation { cancel() }
}

private fun okio.BufferedSource.readBounded(limit: Long): ByteArray {
    val buffer = Buffer()
    while (buffer.size < limit) {
        val read = read(buffer, minOf(8_192L, limit - buffer.size))
        if (read == -1L) break
    }
    return buffer.readByteArray()
}
