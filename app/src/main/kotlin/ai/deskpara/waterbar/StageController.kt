package ai.deskpara.waterbar

import ai.deskpara.waterbar.contracts.Mood
import ai.deskpara.waterbar.contracts.CameraInput
import ai.deskpara.waterbar.contracts.MagicAudio
import ai.deskpara.waterbar.conversation.ConversationRuntime
import ai.deskpara.waterbar.conversation.RuntimeConfiguration
import ai.deskpara.waterbar.conversation.RuntimeFailure
import ai.deskpara.waterbar.conversation.RuntimeMode
import ai.deskpara.waterbar.domain.ConversationState
import ai.deskpara.waterbar.storage.DiagnosticOutcome
import ai.deskpara.waterbar.storage.DiagnosticsRepository
import ai.deskpara.waterbar.storage.CredentialRepository
import ai.deskpara.waterbar.storage.CredentialStatus
import ai.deskpara.waterbar.storage.OperatorSettings
import ai.deskpara.waterbar.storage.OperatorSettingsRepository
import ai.deskpara.waterbar.storage.ServiceCredentials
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

enum class PrivacyIndicator { IDLE, ORIENTING, LISTENING, CAMERA, PROCESSING, SPEAKING, CASTING, CLEANUP, ERROR }

data class AdminUiState(
    val modelBaseUrl: String = "https://llm.whitemirrors.ai/v1",
    val modelId: String = "deepseek-v4-pro",
    val perceptionModelId: String = "qwen3.5-omni-flash",
    val ttsUrl: String = "https://deskpara.whitemirrors.ai/api/v1/tts",
    val credential: String = "",
    val ttsCredential: String = "",
    val credentialStatus: CredentialStatus = CredentialStatus(),
    val mode: RuntimeMode = RuntimeMode.LIVE,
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
    val recipe: AnimationRecipe = AnimationRecipe.IDLE,
    val mood: Mood = Mood.NEUTRAL,
    val indicator: PrivacyIndicator = PrivacyIndicator.IDLE,
    val captureDurationSeconds: Int? = null,
    val subtitle: String? = null,
    val admin: AdminUiState = AdminUiState(),
)

@HiltViewModel
class StageController @Inject constructor(
    private val conversation: ConversationRuntime,
    private val settingsRepository: OperatorSettingsRepository,
    private val diagnosticsRepository: DiagnosticsRepository,
    private val credentialRepository: CredentialRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(StageUiState())
    private var binding: Job? = null
    private var startJob: Job? = null
    private var credentialWriteJob: Job? = null
    val uiState: StateFlow<StageUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                mutableState.update { state ->
                    state.copy(
                        admin = state.admin.fromStored(settings),
                    )
                }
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
        viewModelScope.launch {
            credentialRepository.status.collect { status ->
                mutableState.update { state -> state.copy(admin = state.admin.copy(credentialStatus = status)) }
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
        startJob?.cancel()
        credentialWriteJob?.cancel()
    }

    fun startFromScreen() {
        if (!mutableState.value.startEnabled || mutableState.value.active || mutableState.value.adminVisible) return
        mutableState.update {
            it.copy(
                active = true,
                startEnabled = false,
                recipe = AnimationRecipe.ORIENTING,
                indicator = PrivacyIndicator.ORIENTING,
                captureDurationSeconds = null,
                subtitle = null,
            )
        }
        val admin = mutableState.value.admin
        startJob?.cancel()
        startJob = viewModelScope.launch {
            credentialWriteJob?.join()
            val credentials = runCatching { credentialRepository.readForRuntime() }
                .getOrDefault(ServiceCredentials())
            if (!mutableState.value.active || mutableState.value.adminVisible) return@launch
            conversation.start(
                RuntimeConfiguration(
                    mode = admin.mode,
                    modelBaseUrl = admin.modelBaseUrl,
                    modelId = admin.modelId,
                    perceptionModelId = admin.perceptionModelId,
                    credential = credentials.model,
                    ttsUrl = admin.ttsUrl,
                    ttsCredential = credentials.tts,
                ),
            )
        }
    }

    fun stop() {
        startJob?.cancel()
        mutableState.update {
            it.copy(
                active = false,
                startEnabled = false,
                recipe = AnimationRecipe.IDLE,
                indicator = PrivacyIndicator.IDLE,
                captureDurationSeconds = null,
                subtitle = null,
            )
        }
        conversation.cancel()
    }

    fun openAdmin() {
        mutableState.update {
            if (it.active) it else it.copy(adminVisible = true, indicator = PrivacyIndicator.IDLE)
        }
    }

    fun closeAdmin() {
        persistSettings()
        persistCredentialInputs()
        mutableState.update {
            it.copy(
                adminVisible = false,
                admin = it.admin.copy(credential = "", ttsCredential = "", resetConfirmation = false),
            )
        }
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
            credentialRepository.clear()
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
        startJob?.cancel()
        mutableState.update {
            it.copy(
                active = false,
                adminVisible = false,
                recipe = AnimationRecipe.IDLE,
                indicator = PrivacyIndicator.IDLE,
                captureDurationSeconds = null,
                subtitle = null,
                admin = it.admin.copy(credential = "", ttsCredential = "", resetConfirmation = false),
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
                    recipe = AnimationRecipe.IDLE,
                    mood = Mood.NEUTRAL,
                    indicator = if (failure == null) PrivacyIndicator.IDLE else PrivacyIndicator.ERROR,
                    captureDurationSeconds = null,
                    subtitle = failure?.displayText(),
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
                )
                is ConversationState.SilentReply -> ui.active(
                    recipe = AnimationRecipe.QUIET,
                    indicator = PrivacyIndicator.SPEAKING,
                    mood = state.response.mood,
                    subtitle = state.response.reply,
                )
                is ConversationState.PlayingMagicAudio -> ui.active(
                    recipe = AnimationRecipe.CELEBRATE,
                    indicator = PrivacyIndicator.CASTING,
                    mood = state.response.mood,
                    subtitle = when (requireNotNull(state.response.magicAudio)) {
                        MagicAudio.MOEMOE -> "Moe moe"
                        MagicAudio.NYANYA -> "Nya nya"
                        MagicAudio.OISHIKUNARE -> "Oishiku nare"
                        MagicAudio.MOEMOEKYUUN -> "Moe moe kyun"
                    },
                )
                is ConversationState.Capturing -> ui.active(
                    recipe = if (state.request.camera == CameraInput.OFF) AnimationRecipe.LISTENING else AnimationRecipe.CAMERA_READY,
                    indicator = if (state.request.camera == CameraInput.OFF) PrivacyIndicator.LISTENING else PrivacyIndicator.CAMERA,
                    captureDurationSeconds = maxOf(state.request.micSeconds, state.request.cameraSeconds),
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
                    captureDurationSeconds = null,
                    subtitle = null,
                )
                is ConversationState.Cooldown -> ui.copy(
                    active = false,
                    startEnabled = false,
                    recipe = AnimationRecipe.IDLE,
                    indicator = PrivacyIndicator.IDLE,
                    captureDurationSeconds = null,
                    subtitle = null,
                )
                is ConversationState.ErrorRecovery -> ui.copy(
                    active = false,
                    startEnabled = false,
                    recipe = AnimationRecipe.ERROR,
                    indicator = PrivacyIndicator.ERROR,
                    captureDurationSeconds = null,
                    subtitle = failure?.displayText() ?: "Recovery required",
                    admin = ui.admin.copy(recoveryRequired = true),
                )
            }
        }
    }

    private fun persistSettings() {
        val admin = uiState.value.admin
        viewModelScope.launch {
            runCatching { settingsRepository.save(admin.toStored()) }
        }
    }

    private fun persistCredentialInputs() {
        val input = uiState.value.admin
        if (input.credential.isEmpty() && input.ttsCredential.isEmpty()) return
        credentialWriteJob?.cancel()
        credentialWriteJob = viewModelScope.launch {
            runCatching {
                val current = credentialRepository.readForRuntime()
                credentialRepository.replace(
                    ServiceCredentials(
                        model = input.credential.ifEmpty { current.model },
                        tts = input.ttsCredential.ifEmpty { current.tts },
                    ),
                )
            }
        }
    }

    private fun StageUiState.active(
        recipe: AnimationRecipe,
        indicator: PrivacyIndicator,
        mood: Mood = this.mood,
        subtitle: String? = this.subtitle,
        captureDurationSeconds: Int? = null,
    ): StageUiState = copy(
        active = true,
        startEnabled = false,
        recipe = recipe,
        indicator = indicator,
        captureDurationSeconds = captureDurationSeconds,
        mood = mood,
        subtitle = subtitle,
    )
}

private fun AdminUiState.toStored(): OperatorSettings = OperatorSettings(
    mode = StoredRuntimeMode.valueOf(mode.name),
    modelBaseUrl = modelBaseUrl,
    modelId = modelId,
    perceptionModelId = perceptionModelId,
    ttsUrl = ttsUrl,
    earDevice = earDevice,
    directionDevice = directionDevice,
)

private fun AdminUiState.fromStored(settings: OperatorSettings): AdminUiState = copy(
    modelBaseUrl = settings.modelBaseUrl,
    modelId = settings.modelId,
    perceptionModelId = settings.perceptionModelId,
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
