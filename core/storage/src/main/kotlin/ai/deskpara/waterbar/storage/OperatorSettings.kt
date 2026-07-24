package ai.deskpara.waterbar.storage

import java.net.URI

enum class StoredRuntimeMode { OFFLINE, DEMO, LIVE }

data class OperatorSettings(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val mode: StoredRuntimeMode = StoredRuntimeMode.OFFLINE,
    val modelBaseUrl: String = DEFAULT_MODEL_BASE_URL,
    val modelId: String = DEFAULT_MODEL_ID,
    val ttsUrl: String = DEFAULT_TTS_URL,
    val earDevice: String = DEFAULT_EAR_DEVICE,
    val directionDevice: String = "",
    val quietMode: Boolean = false,
    val hotwordThreshold: Float = DEFAULT_HOTWORD_THRESHOLD,
) {
    init {
        require(schemaVersion == CURRENT_SCHEMA_VERSION)
        requireCanonicalHttps(modelBaseUrl)
        requireCanonicalHttps(ttsUrl)
        requireIdentifier(modelId, allowEmpty = false)
        requireIdentifier(earDevice, allowEmpty = false)
        requireIdentifier(directionDevice, allowEmpty = true)
        require(hotwordThreshold.isFinite() && hotwordThreshold in 0f..1f)
    }
}

internal fun requireCanonicalHttps(value: String) {
    val uri = runCatching { URI(value) }.getOrNull()
    require(uri != null && uri.scheme == "https" && !uri.host.isNullOrBlank())
    require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
    require(!value.endsWith('/') && "/../" !in value && "/./" !in value)
}

private fun requireIdentifier(value: String, allowEmpty: Boolean) {
    require((allowEmpty && value.isEmpty()) || IDENTIFIER.matches(value))
}

const val CURRENT_SCHEMA_VERSION = 1
const val DEFAULT_MODEL_BASE_URL = "https://llm.whitemirrors.ai/v1"
const val DEFAULT_MODEL_ID = "qwen3.5-omni-flash"
const val DEFAULT_TTS_URL = "https://deskpara.whitemirrors.ai/api/v1/tts"
const val DEFAULT_EAR_DEVICE = "CatEars"
const val DEFAULT_HOTWORD_THRESHOLD = 0.65f
private val IDENTIFIER = Regex("^[A-Za-z0-9._ -]{1,200}$")
