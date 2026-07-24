package ai.deskpara.waterbar

import ai.deskpara.waterbar.contracts.Mood
import ai.deskpara.waterbar.stage.AnimationRecipe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class PrivacyIndicator { IDLE, ORIENTING, LISTENING, CAMERA, PROCESSING, SPEAKING, CLEANUP, ERROR }

enum class RuntimeMode { OFFLINE, DEMO, LIVE }

data class AdminUiState(
    val modelBaseUrl: String = "https://llm.whitemirrors.ai/v1",
    val modelId: String = "qwen3.5-omni-flash",
    val ttsUrl: String = "https://deskpara.whitemirrors.ai/api/v1/tts",
    val credential: String = "",
    val mode: RuntimeMode = RuntimeMode.OFFLINE,
    val earDevice: String = "CatEars",
    val directionDevice: String = "",
    val resetConfirmation: Boolean = false,
    val calibrationConfirmed: Boolean = false,
)

data class StageUiState(
    val active: Boolean = false,
    val adminVisible: Boolean = false,
    val quietMode: Boolean = false,
    val recipe: AnimationRecipe = AnimationRecipe.IDLE,
    val mood: Mood = Mood.NEUTRAL,
    val indicator: PrivacyIndicator = PrivacyIndicator.IDLE,
    val subtitle: String? = null,
    val waterName: String? = null,
    val admin: AdminUiState = AdminUiState(),
) {
    val sensitive: Boolean get() = active || adminVisible
}

class StageController {
    private val mutableState = MutableStateFlow(StageUiState())
    val uiState: StateFlow<StageUiState> = mutableState.asStateFlow()

    fun startFromScreen() {
        mutableState.update {
            if (it.active || it.adminVisible) it else it.copy(
                active = true,
                recipe = AnimationRecipe.ORIENTING,
                indicator = PrivacyIndicator.ORIENTING,
                subtitle = null,
                waterName = null,
            )
        }
    }

    fun stop() {
        mutableState.update {
            it.copy(
                active = false,
                recipe = AnimationRecipe.IDLE,
                indicator = PrivacyIndicator.IDLE,
                subtitle = null,
                waterName = null,
            )
        }
    }

    fun setQuiet(enabled: Boolean) {
        mutableState.update {
            val recipe = when {
                !it.active -> it.recipe
                enabled -> AnimationRecipe.QUIET
                it.recipe == AnimationRecipe.QUIET -> AnimationRecipe.ORIENTING
                else -> it.recipe
            }
            it.copy(quietMode = enabled, recipe = recipe)
        }
    }

    fun openAdmin() {
        mutableState.update {
            if (it.active) it else it.copy(adminVisible = true, indicator = PrivacyIndicator.IDLE)
        }
    }

    fun closeAdmin() {
        mutableState.update { it.copy(adminVisible = false, admin = it.admin.copy(credential = "", resetConfirmation = false)) }
    }

    fun updateAdmin(transform: (AdminUiState) -> AdminUiState) {
        mutableState.update { if (it.adminVisible) it.copy(admin = transform(it.admin)) else it }
    }

    fun requestReset() = updateAdmin { it.copy(resetConfirmation = true) }

    fun cancelReset() = updateAdmin { it.copy(resetConfirmation = false) }

    fun confirmReset() {
        mutableState.update { it.copy(admin = AdminUiState()) }
    }

    fun confirmCalibration() = updateAdmin { it.copy(calibrationConfirmed = true) }

    fun onBackgrounded() {
        mutableState.update {
            it.copy(
                active = false,
                adminVisible = false,
                recipe = AnimationRecipe.IDLE,
                indicator = PrivacyIndicator.IDLE,
                subtitle = null,
                waterName = null,
                admin = it.admin.copy(credential = "", resetConfirmation = false),
            )
        }
    }
}
