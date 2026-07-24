package ai.deskpara.waterbar

import ai.deskpara.waterbar.contracts.Mood
import ai.deskpara.waterbar.contracts.CameraInput
import ai.deskpara.waterbar.conversation.ConversationRuntime
import ai.deskpara.waterbar.conversation.RuntimeConfiguration
import ai.deskpara.waterbar.conversation.RuntimeFailure
import ai.deskpara.waterbar.conversation.RuntimeMode
import ai.deskpara.waterbar.domain.ConversationState
import ai.deskpara.waterbar.storage.DiagnosticOutcome
import ai.deskpara.waterbar.storage.DiagnosticsRepository
import ai.deskpara.waterbar.storage.OperatorSettings
import ai.deskpara.waterbar.storage.OperatorSettingsRepository
import ai.deskpara.waterbar.storage.StoredRuntimeMode
import ai.deskpara.waterbar.stage.AnimationRecipe
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PrivacyIndicator { IDLE, ORIENTING, LISTENING, CAMERA, PROCESSING, SPEAKING, CLEANUP, ERROR }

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
    val diagnosticSessions: Long = 0,
    val diagnosticOutcome: DiagnosticOutcome = DiagnosticOutcome.NONE,
    val diagnosticEndpointHost: String = "",
    val recoveryRequired: Boolean = false,
)

data class StageUiState(
    val active: Boolean = false,
    val startEnabled: Boolean = true,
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

@HiltViewModel
class StageController @Inject constructor(
    private val conversation: ConversationRuntime,
    private val settingsRepository: OperatorSettingsRepository,
    private val diagnosticsRepository: DiagnosticsRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(StageUiState())
    private var binding: Job? = null
    val uiState: StateFlow<StageUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                mutableState.update { state ->
                    state.copy(
                        quietMode = settings.quietMode,
                        admin = state.admin.fromStored(settings),
                    )
                }
                conversation.setQuiet(settings.quietMode)
            }
        }
        viewModelScope.launch {
            diagnosticsRepository.snapshot.collect { snapshot ->
                mutableState.update { state ->
                    state.copy(
                        admin = state.admin.copy(
                            diagnosticSessions = snapshot.aggregateSessionCount,
                            diagnosticOutcome = snapshot.outcome,
                            diagnosticEndpointHost = snapshot.endpointHost,
                        ),
                    )
                }
            }
        }
    }

    fun bind(scope: CoroutineScope) {
        if (binding?.isActive == true) return
        binding = combine(conversation.state, conversation.failure) { state, failure -> state to failure }
            .onEach { (state, failure) -> applyConversation(state, failure) }
            .launchIn(scope)
    }

    override fun onCleared() {
        binding?.cancel()
    }

    fun startFromScreen() {
        if (!mutableState.value.startEnabled || mutableState.value.active || mutableState.value.adminVisible) return
        mutableState.update {
            it.copy(
                active = true,
                startEnabled = false,
                recipe = AnimationRecipe.ORIENTING,
                indicator = PrivacyIndicator.ORIENTING,
                subtitle = null,
                waterName = null,
            )
        }
        val admin = mutableState.value.admin
        conversation.start(
            RuntimeConfiguration(
                mode = admin.mode,
                modelBaseUrl = admin.modelBaseUrl,
                modelId = admin.modelId,
                credential = admin.credential,
                ttsUrl = admin.ttsUrl,
            ),
        )
    }

    fun stop() {
        mutableState.update {
            it.copy(
                active = false,
                startEnabled = false,
                recipe = AnimationRecipe.IDLE,
                indicator = PrivacyIndicator.IDLE,
                subtitle = null,
                waterName = null,
            )
        }
        conversation.cancel()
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
        conversation.setQuiet(enabled)
        persistSettings()
    }

    fun openAdmin() {
        mutableState.update {
            if (it.active) it else it.copy(adminVisible = true, indicator = PrivacyIndicator.IDLE)
        }
    }

    fun closeAdmin() {
        persistSettings()
        mutableState.update { it.copy(adminVisible = false, admin = it.admin.copy(credential = "", resetConfirmation = false)) }
    }

    fun updateAdmin(transform: (AdminUiState) -> AdminUiState) {
        mutableState.update { if (it.adminVisible) it.copy(admin = transform(it.admin)) else it }
    }

    fun requestReset() = updateAdmin { it.copy(resetConfirmation = true) }

    fun cancelReset() = updateAdmin { it.copy(resetConfirmation = false) }

    fun confirmReset() {
        mutableState.update { it.copy(admin = AdminUiState()) }
        viewModelScope.launch {
            settingsRepository.clearAll()
            diagnosticsRepository.clear()
        }
    }

    fun confirmCalibration() = updateAdmin { it.copy(calibrationConfirmed = true) }

    fun retryCleanup() {
        val state = mutableState.value
        if (!state.adminVisible || !state.admin.recoveryRequired) return
        mutableState.update { it.copy(adminVisible = false) }
        conversation.retryCleanup()
    }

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
        conversation.lifecycleStopped()
    }

    fun onAudioPermissionChanged(granted: Boolean) {
        conversation.audioPermissionChanged(granted)
    }

    private fun applyConversation(state: ConversationState, failure: RuntimeFailure?) {
        mutableState.update { ui ->
            if (ui.adminVisible) return@update ui
            when (state) {
                is ConversationState.Idle -> ui.copy(
                    active = false,
                    startEnabled = true,
                    quietMode = state.quietMode,
                    recipe = AnimationRecipe.IDLE,
                    mood = Mood.NEUTRAL,
                    indicator = if (failure == null) PrivacyIndicator.IDLE else PrivacyIndicator.ERROR,
                    subtitle = failure?.displayText(),
                    waterName = null,
                    admin = ui.admin.copy(recoveryRequired = false),
                )
                is ConversationState.Starting -> ui.active(
                    recipe = AnimationRecipe.ORIENTING,
                    indicator = PrivacyIndicator.ORIENTING,
                )
                is ConversationState.RequestingTurn -> ui.active(
                    recipe = AnimationRecipe.THINKING,
                    indicator = PrivacyIndicator.PROCESSING,
                )
                is ConversationState.Speaking -> ui.active(
                    recipe = state.response.mood.speakingRecipe(),
                    indicator = PrivacyIndicator.SPEAKING,
                    mood = state.response.mood,
                    subtitle = state.response.reply,
                    waterName = state.response.drinkName,
                )
                is ConversationState.SilentReply -> ui.active(
                    recipe = AnimationRecipe.QUIET,
                    indicator = PrivacyIndicator.SPEAKING,
                    mood = state.response.mood,
                    subtitle = state.response.reply,
                    waterName = state.response.drinkName,
                )
                is ConversationState.Capturing -> ui.active(
                    recipe = if (state.request.camera == CameraInput.OFF) AnimationRecipe.LISTENING else AnimationRecipe.CAMERA_READY,
                    indicator = if (state.request.camera == CameraInput.OFF) PrivacyIndicator.LISTENING else PrivacyIndicator.CAMERA,
                )
                is ConversationState.Perceiving -> ui.active(
                    recipe = AnimationRecipe.THINKING,
                    indicator = PrivacyIndicator.PROCESSING,
                )
                is ConversationState.ClosingCleanup -> ui.copy(
                    active = false,
                    startEnabled = false,
                    recipe = AnimationRecipe.IDLE,
                    indicator = PrivacyIndicator.CLEANUP,
                    subtitle = null,
                    waterName = null,
                )
                is ConversationState.Cooldown -> ui.copy(
                    active = false,
                    startEnabled = false,
                    recipe = AnimationRecipe.IDLE,
                    indicator = PrivacyIndicator.IDLE,
                    subtitle = null,
                    waterName = null,
                )
                is ConversationState.ErrorRecovery -> ui.copy(
                    active = false,
                    startEnabled = false,
                    recipe = AnimationRecipe.ERROR,
                    indicator = PrivacyIndicator.ERROR,
                    subtitle = failure?.displayText() ?: "Recovery required",
                    waterName = null,
                    admin = ui.admin.copy(recoveryRequired = true),
                )
            }
        }
    }

    private fun persistSettings() {
        val admin = uiState.value.admin
        val quiet = uiState.value.quietMode
        viewModelScope.launch {
            runCatching { settingsRepository.save(admin.toStored(quiet)) }
        }
    }

    private fun StageUiState.active(
        recipe: AnimationRecipe,
        indicator: PrivacyIndicator,
        mood: Mood = this.mood,
        subtitle: String? = this.subtitle,
        waterName: String? = this.waterName,
    ): StageUiState = copy(
        active = true,
        startEnabled = false,
        recipe = recipe,
        indicator = indicator,
        mood = mood,
        subtitle = subtitle,
        waterName = waterName,
    )
}

private fun AdminUiState.toStored(quietMode: Boolean): OperatorSettings = OperatorSettings(
    mode = StoredRuntimeMode.valueOf(mode.name),
    modelBaseUrl = modelBaseUrl,
    modelId = modelId,
    ttsUrl = ttsUrl,
    earDevice = earDevice,
    directionDevice = directionDevice,
    quietMode = quietMode,
)

private fun AdminUiState.fromStored(settings: OperatorSettings): AdminUiState = copy(
    modelBaseUrl = settings.modelBaseUrl,
    modelId = settings.modelId,
    ttsUrl = settings.ttsUrl,
    mode = RuntimeMode.valueOf(settings.mode.name),
    earDevice = settings.earDevice,
    directionDevice = settings.directionDevice,
)

private fun Mood.speakingRecipe(): AnimationRecipe = when (this) {
    Mood.NEUTRAL -> AnimationRecipe.SPEAKING_NEUTRAL
    Mood.ANNOYED_CUTE -> AnimationRecipe.SPEAKING_GRUMPY
    Mood.SOFT, Mood.SUPPORTIVE -> AnimationRecipe.COMFORT
    Mood.HAPPY -> AnimationRecipe.CELEBRATE
    Mood.QUIET -> AnimationRecipe.QUIET
    Mood.CONFUSED -> AnimationRecipe.ERROR
}

private fun RuntimeFailure.displayText(): String = when (this) {
    RuntimeFailure.CONFIGURATION_REQUIRED -> "Live configuration required"
    RuntimeFailure.LIVE_ADAPTER_UNAVAILABLE -> "Live adapter unavailable"
    RuntimeFailure.PERMISSION_DENIED, RuntimeFailure.CAPTURE_DENIED -> "Permission required"
    RuntimeFailure.MODEL_TIMEOUT, RuntimeFailure.PERCEPTION_TIMEOUT, RuntimeFailure.TTS_TIMEOUT -> "Timed out - using local fallback"
    else -> "Local fallback active"
}
