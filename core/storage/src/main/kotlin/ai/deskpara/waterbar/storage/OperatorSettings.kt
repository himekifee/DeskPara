package ai.deskpara.waterbar.storage

import java.net.URI

enum class StoredRuntimeMode { OFFLINE, DEMO, LIVE }

data class OperatorSettings(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val mode: StoredRuntimeMode = StoredRuntimeMode.LIVE,
    val modelBaseUrl: String = DEFAULT_MODEL_BASE_URL,
    val modelId: String = DEFAULT_MODEL_ID,
    val perceptionModelId: String = DEFAULT_PERCEPTION_MODEL_ID,
    val ttsUrl: String = DEFAULT_TTS_URL,
    val earDevice: String = DEFAULT_EAR_DEVICE,
    val directionDevice: String = "",
    val hotwordThreshold: Float = DEFAULT_HOTWORD_THRESHOLD,
) {
    init {
        require(schemaVersion == CURRENT_SCHEMA_VERSION)
        requireCanonicalHttps(modelBaseUrl)
        requireCanonicalHttps(ttsUrl)
        requireIdentifier(modelId, allowEmpty = false)
        requireIdentifier(perceptionModelId, allowEmpty = false)
        requireIdentifier(earDevice, allowEmpty = false)
        requireIdentifier(directionDevice, allowEmpty = true)
        require(hotwordThreshold.isFinite() && hotwordThreshold in 0f..1f)
    }
}

internal fun requireCanonicalHttps(value: String) {
    val uri = runCatching { URI(value) }.getOrNull()
    require(uri != null && uri.scheme == "https" && !uri.host.isNullOrBlank())
    require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
    val host = requireNotNull(uri.host)
    require(host == host.lowercase() && HOST.matches(host) && !host.endsWith('.'))
    require(uri.port == -1 || uri.port in 1..65_535 && uri.port != 443)
    require('%' !in value && !value.endsWith('/') && "//" !in uri.rawPath)
    require(uri.rawPath.split('/').none { it == "." || it == ".." })
    require(uri.toASCIIString() == value && uri.normalize() == uri)
}

private fun requireIdentifier(value: String, allowEmpty: Boolean) {
    require((allowEmpty && value.isEmpty()) || IDENTIFIER.matches(value))
}

const val CURRENT_SCHEMA_VERSION = 2
const val DEFAULT_MODEL_BASE_URL = "https://llm.whitemirrors.ai/v1"
const val DEFAULT_MODEL_ID = "deepseek-v4-pro"
const val DEFAULT_PERCEPTION_MODEL_ID = "qwen3.5-omni-flash"
const val DEFAULT_TTS_URL = "https://deskpara.whitemirrors.ai/api/v1/tts"
const val DEFAULT_EAR_DEVICE = "CatEars"
const val DEFAULT_HOTWORD_THRESHOLD = 0.65f
private val IDENTIFIER = Regex("^[A-Za-z0-9._ -]{1,200}$")
private val HOST = Regex("^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)(?:\\.(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?))*$")
