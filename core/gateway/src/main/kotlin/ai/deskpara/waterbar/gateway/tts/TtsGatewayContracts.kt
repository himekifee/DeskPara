package ai.deskpara.waterbar.gateway.tts

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

const val DEFAULT_TTS_URL = "https://deskpara.whitemirrors.ai/api/v1/tts"
const val MAX_TTS_RESPONSE_BYTES = 6L * 1024 * 1024

@ConsistentCopyVisibility
data class TtsGatewayConfig private constructor(
    val url: HttpUrl,
    val credential: String?,
    val timeoutMs: Long,
) {
    companion object {
        fun create(
            url: String = DEFAULT_TTS_URL,
            credential: String? = null,
            allowLoopbackForTests: Boolean = false,
            timeoutMs: Long = 15_000,
        ): TtsGatewayConfig {
            val parsed = url.toHttpUrlOrNull() ?: throw TtsConfigurationException()
            val loopback = parsed.host == "localhost" || parsed.host == "127.0.0.1"
            val canonical = parsed.toString().let { if (parsed.encodedPath == "/") it.removeSuffix("/") else it }
            require(
                (parsed.isHttps || allowLoopbackForTests && loopback && parsed.scheme == "http") &&
                    parsed.username.isEmpty() && parsed.password.isEmpty() && parsed.query == null &&
                    parsed.fragment == null && url == canonical && '%' !in url && !url.endsWith('/') &&
                    parsed.encodedPathSegments.none { it == "." || it == ".." },
            )
            credential?.let { require(it.isNotBlank() && it.length <= 2_048 && it.none(Char::isISOControl)) }
            require(timeoutMs in 1..15_000)
            return TtsGatewayConfig(parsed, credential, timeoutMs)
        }

    }
}

class TtsConfigurationException : IllegalArgumentException("invalid TTS configuration")

data class TtsRequest(val reply: String, val effectId: String)

enum class TtsFailure {
    UNAUTHORIZED,
    RATE_LIMITED,
    SERVER_ERROR,
    TIMEOUT,
    EMPTY_WAV,
    INVALID_WAV,
    WRONG_MIME,
    CROSS_ORIGIN_REDIRECT,
    REDIRECT_REJECTED,
    RESPONSE_TOO_LARGE,
    HTTP_STATUS,
    TRANSPORT_AMBIGUOUS,
}

sealed interface TtsResult {
    data class Success(val wav: ByteArray) : TtsResult {
        override fun equals(other: Any?): Boolean = other is Success && wav.contentEquals(other.wav)
        override fun hashCode(): Int = wav.contentHashCode()
    }

    data class Failure(val reason: TtsFailure) : TtsResult
}

fun interface TtsGateway {
    suspend fun synthesize(request: TtsRequest): TtsResult
}

internal fun validateReply(reply: String) {
    require(reply.isNotBlank() && reply.codePointCount(0, reply.length) in 1..80)
    require('\r' !in reply && '\n' !in reply)
}

internal fun validateEffectId(effectId: String) {
    require(effectId.isNotEmpty() && effectId.length <= 200 && effectId.all { it.code in 0x21..0x7e })
}
