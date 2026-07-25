package ai.deskpara.waterbar.gateway.tts

import android.annotation.SuppressLint
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer

class JsonToWavTtsGateway(
    baseClient: OkHttpClient,
    private val config: TtsGatewayConfig,
    private val debugLog: (String) -> Unit = {},
) : TtsGateway {
    private val client = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(config.timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(config.timeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(config.timeoutMs, TimeUnit.MILLISECONDS)
        .apply(InsecureTls::install)
        .build()

    override suspend fun synthesize(request: TtsRequest): TtsResult {
        validateReply(request.reply)
        validateEffectId(request.effectId)
        debugLog("tts_request effect_id=${request.effectId} input=${request.reply}")
        val body = JSON.encodeToString(TtsBody(request.reply)).encodeToByteArray()
        val httpRequest = Request.Builder()
            .url(config.url)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "audio/wav")
            .header("X-Request-ID", request.effectId)
            .apply { config.credential?.let { header("Authorization", "Bearer $it") } }
            .build()
        val result = try {
            withTimeout(config.timeoutMs) {
                execute(client.newCall(httpRequest), request.effectId)
            }
        } catch (error: TimeoutCancellationException) {
            debugException(request.effectId, error)
            TtsResult.Failure(TtsFailure.TIMEOUT)
        } catch (cancelled: CancellationException) {
            debugLog("tts_result effect_id=${request.effectId} cancelled=true")
            throw cancelled
        } catch (error: InterruptedIOException) {
            debugException(request.effectId, error)
            TtsResult.Failure(TtsFailure.TIMEOUT)
        } catch (error: IOException) {
            debugException(request.effectId, error)
            TtsResult.Failure(TtsFailure.TRANSPORT_AMBIGUOUS)
        }
        debugResult(request.effectId, result)
        return result
    }

    private suspend fun execute(call: Call, effectId: String): TtsResult {
        val response = call.await()
        val cancellation = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) call.cancel()
        }
        return try {
            withContext(Dispatchers.IO) { response.use { classify(it, effectId) } }
        } finally {
            cancellation.dispose()
        }
    }

    private fun classify(response: Response, effectId: String): TtsResult {
        val mime = response.body.contentType()?.let { "${it.type}/${it.subtype}" }
        val bytes = response.body.source().readBounded(MAX_TTS_RESPONSE_BYTES + 1)
        val oversized = bytes.size > MAX_TTS_RESPONSE_BYTES
        debugLog(
            "tts_http effect_id=$effectId status=${response.code} mime=${mime ?: "none"} " +
                "response_bytes=${bytes.size} oversized=$oversized",
        )
        val text = bytes.debugTextOrNull()
        debugLog(
            if (text == null) "tts_response_body effect_id=$effectId omitted=binary"
            else "tts_response_body effect_id=$effectId body=$text",
        )
        if (oversized) return TtsResult.Failure(TtsFailure.RESPONSE_TOO_LARGE)
        when (response.code) {
            401 -> return TtsResult.Failure(TtsFailure.UNAUTHORIZED)
            429 -> return TtsResult.Failure(TtsFailure.RATE_LIMITED)
            in 500..599 -> return TtsResult.Failure(TtsFailure.SERVER_ERROR)
            in 300..399 -> return TtsResult.Failure(classifyRedirect(response))
        }
        if (!response.isSuccessful) return TtsResult.Failure(TtsFailure.HTTP_STATUS)
        if (mime !in WAV_MEDIA_TYPES) return TtsResult.Failure(TtsFailure.WRONG_MIME)
        if (bytes.isEmpty()) return TtsResult.Failure(TtsFailure.EMPTY_WAV)
        if (!WavValidation.isPlayable(bytes)) return TtsResult.Failure(TtsFailure.INVALID_WAV)
        return TtsResult.Success(bytes)
    }

    private fun debugException(effectId: String, error: Exception) {
        debugLog(
            "tts_exception effect_id=$effectId type=${error.javaClass.simpleName} " +
                "message=${error.message.orEmpty()}",
        )
    }

    private fun debugResult(effectId: String, result: TtsResult) {
        val outcome = when (result) {
            is TtsResult.Success -> "success=true wav_bytes=${result.wav.size}"
            is TtsResult.Failure -> "failure=${result.reason.name}"
        }
        debugLog("tts_result effect_id=$effectId $outcome")
    }

    private fun classifyRedirect(response: Response): TtsFailure {
        val location = response.header("Location") ?: return TtsFailure.REDIRECT_REJECTED
        val target = config.url.resolve(location) ?: return TtsFailure.CROSS_ORIGIN_REDIRECT
        return if (target.origin() == config.url.origin()) {
            TtsFailure.REDIRECT_REJECTED
        } else {
            TtsFailure.CROSS_ORIGIN_REDIRECT
        }
    }

    private fun HttpUrl.origin(): Triple<String, String, Int> = Triple(scheme, host, port)

    @Serializable
    private data class TtsBody(val input: String)

    companion object {
        private val JSON = Json {
            encodeDefaults = true
            explicitNulls = true
            prettyPrint = false
        }
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private val WAV_MEDIA_TYPES = setOf("audio/wav", "audio/x-wav")
    }
}

private fun ByteArray.debugTextOrNull(): String? {
    val text = decodeToString()
    return text.takeIf { value ->
        value.all { character -> character == '\n' || character == '\r' || character == '\t' || !character.isISOControl() }
    }
}

/**
 * The operator-hosted TTS endpoint is served through an frp tunnel whose
 * certificate the platform trust store cannot verify (`curl -k` semantics).
 * TLS verification is skipped for the TTS client only; request/response
 * validation (status, MIME, playable WAV, size cap) still applies.
 */
@SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager", "BadHostnameVerifier")
private object InsecureTls {
    fun install(builder: OkHttpClient.Builder) {
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        builder.sslSocketFactory(context.socketFactory, trustManager)
        builder.hostnameVerifier { _, _ -> true }
    }
}

object WavValidation {
    fun isPlayable(bytes: ByteArray): Boolean {
        if (bytes.size < 44 || ascii(bytes, 0, 4) != "RIFF" || ascii(bytes, 8, 4) != "WAVE") return false
        val declaredSize = uint32(bytes, 4) ?: return false
        if (declaredSize + 8 > bytes.size) return false
        var offset = 12
        var formatValid = false
        var dataBytes = 0L
        while (offset + 8 <= bytes.size) {
            val id = ascii(bytes, offset, 4)
            val size = uint32(bytes, offset + 4) ?: return false
            val dataStart = offset + 8
            val dataEnd = dataStart.toLong() + size
            if (dataEnd > bytes.size) return false
            if (id == "fmt ") {
                if (size < 16 || dataStart + 16 > bytes.size) return false
                formatValid = uint16(bytes, dataStart) == 1 &&
                    uint16(bytes, dataStart + 2) == 1 &&
                    uint32(bytes, dataStart + 4) in 8_000L..48_000L &&
                    uint16(bytes, dataStart + 14) == 16
            } else if (id == "data") {
                dataBytes = size
            }
            offset = (dataEnd + (size and 1L)).toInt()
        }
        return formatValid && dataBytes > 0
    }

    private fun ascii(bytes: ByteArray, offset: Int, count: Int): String =
        bytes.copyOfRange(offset, offset + count).decodeToString()

    private fun uint16(bytes: ByteArray, offset: Int): Int? = if (offset + 2 <= bytes.size) {
        ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff
    } else {
        null
    }

    private fun uint32(bytes: ByteArray, offset: Int): Long? = if (offset + 4 <= bytes.size) {
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
    } else {
        null
    }
}

private fun okio.BufferedSource.readBounded(limit: Long): ByteArray {
    val sink = Buffer()
    var remaining = limit
    while (remaining > 0) {
        val read = read(sink, minOf(remaining, 64 * 1024L))
        if (read == -1L) break
        remaining -= read
    }
    return sink.readByteArray()
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isCompleted) continuation.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) else response.close()
        }
    })
}
