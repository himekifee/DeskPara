package ai.deskpara.waterbar.gateway.tts

import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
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
) : TtsGateway {
    private val client = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(config.timeoutMs, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun synthesize(request: TtsRequest): TtsResult {
        validateReply(request.reply)
        validateEffectId(request.effectId)
        val body = JSON.encodeToString(TtsBody(request.reply)).encodeToByteArray()
        val httpRequest = Request.Builder()
            .url(config.url)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "audio/wav")
            .header("X-Request-ID", request.effectId)
            .apply { config.credential?.let { header("Authorization", "Bearer $it") } }
            .build()
        return try {
            withTimeout(config.timeoutMs) {
                execute(client.newCall(httpRequest))
            }
        } catch (_: TimeoutCancellationException) {
            TtsResult.Failure(TtsFailure.TIMEOUT)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: InterruptedIOException) {
            TtsResult.Failure(TtsFailure.TIMEOUT)
        } catch (_: IOException) {
            TtsResult.Failure(TtsFailure.TRANSPORT_AMBIGUOUS)
        }
    }

    private suspend fun execute(call: Call): TtsResult {
        val response = call.await()
        val cancellation = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) call.cancel()
        }
        return try {
            withContext(Dispatchers.IO) { response.use(::classify) }
        } finally {
            cancellation.dispose()
        }
    }

    private fun classify(response: Response): TtsResult {
        when (response.code) {
            401 -> return TtsResult.Failure(TtsFailure.UNAUTHORIZED)
            429 -> return TtsResult.Failure(TtsFailure.RATE_LIMITED)
            in 500..599 -> return TtsResult.Failure(TtsFailure.SERVER_ERROR)
            in 300..399 -> return TtsResult.Failure(classifyRedirect(response))
        }
        if (!response.isSuccessful) return TtsResult.Failure(TtsFailure.HTTP_STATUS)
        val mime = response.body.contentType()?.let { "${it.type}/${it.subtype}" }
        if (mime !in WAV_MEDIA_TYPES) return TtsResult.Failure(TtsFailure.WRONG_MIME)
        val wav = response.body.source().readBounded(MAX_TTS_RESPONSE_BYTES + 1)
        if (wav.size > MAX_TTS_RESPONSE_BYTES) return TtsResult.Failure(TtsFailure.RESPONSE_TOO_LARGE)
        if (wav.isEmpty()) return TtsResult.Failure(TtsFailure.EMPTY_WAV)
        if (!WavValidation.isPlayable(wav)) return TtsResult.Failure(TtsFailure.INVALID_WAV)
        return TtsResult.Success(wav)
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
                    uint32(bytes, dataStart + 4) == 16_000L &&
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
