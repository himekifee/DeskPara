package ai.deskpara.waterbar

import ai.deskpara.waterbar.stage.AnimationRecipe
import ai.deskpara.waterbar.contracts.MagicAudio
import ai.deskpara.waterbar.contracts.TurnResponse
import ai.deskpara.waterbar.contracts.TurnResponseFactory
import ai.deskpara.waterbar.conversation.ConversationRuntime
import ai.deskpara.waterbar.conversation.RuntimeConfiguration
import ai.deskpara.waterbar.conversation.RuntimeFailure
import ai.deskpara.waterbar.conversation.TraceEntry
import ai.deskpara.waterbar.domain.ConversationState
import ai.deskpara.waterbar.domain.ConversationEvent
import ai.deskpara.waterbar.domain.ConversationReducer
import ai.deskpara.waterbar.domain.EffectId
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.SessionGeneration
import ai.deskpara.waterbar.domain.SessionTrigger
import ai.deskpara.waterbar.domain.TurnOrdinal
import ai.deskpara.waterbar.storage.DiagnosticDockState
import ai.deskpara.waterbar.storage.DiagnosticOutcome
import ai.deskpara.waterbar.storage.DiagnosticSnapshot
import ai.deskpara.waterbar.storage.DiagnosticsRepository
import ai.deskpara.waterbar.storage.CredentialRepository
import ai.deskpara.waterbar.storage.CredentialStatus
import ai.deskpara.waterbar.storage.OperatorSettings
import ai.deskpara.waterbar.storage.OperatorSettingsRepository
import ai.deskpara.waterbar.storage.ServiceCredentials
import ai.deskpara.waterbar.storage.StoredRuntimeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StageControllerTest {
    @Test
    fun `screen start is visible active and stop clears all content`() {
        val controller = controller()
        controller.startFromScreen()
        assertTrue(controller.uiState.value.active)
        assertEquals(PrivacyIndicator.ORIENTING, controller.uiState.value.indicator)
        controller.stop()
        val idle = controller.uiState.value
        assertFalse(idle.active)
        assertEquals(AnimationRecipe.IDLE, idle.recipe)
        assertNull(idle.subtitle)
    }

    @Test
    fun `admin cannot open over capture and credential input is destroyed on every exit`() {
        val controller = controller()
        controller.startFromScreen()
        controller.openAdmin()
        assertFalse(controller.uiState.value.adminVisible)
        controller.stop()
        controller.openAdmin()
        controller.updateAdmin { it.copy(credential = "sentinel-secret") }
        controller.closeAdmin()
        assertEquals("", controller.uiState.value.admin.credential)

        controller.openAdmin()
        controller.updateAdmin { it.copy(credential = "second-sentinel") }
        controller.onBackgrounded()
        assertEquals("", controller.uiState.value.admin.credential)
        assertFalse(controller.uiState.value.adminVisible)
    }

    @Test
    fun `live start reads persisted credentials without exposing them in UI`() = runTest {
        val runtime = FakeConversationRuntime()
        val credentials = FakeCredentialRepository(ServiceCredentials("persisted-model", "persisted-tts"))
        val controller = controller(runtime, credentials)
        controller.openAdmin()
        controller.updateAdmin { it.copy(mode = ai.deskpara.waterbar.conversation.RuntimeMode.LIVE) }
        controller.closeAdmin()
        runCurrent()
        controller.startFromScreen()
        val started = runtime.started.filterNotNull().first()

        assertEquals("persisted-model", started.credential)
        assertEquals("persisted-tts", started.ttsCredential)
        assertEquals("", controller.uiState.value.admin.credential)
        assertEquals("", controller.uiState.value.admin.ttsCredential)
    }

    @Test
    fun `reset requires a separate confirmation`() {
        val controller = controller()
        controller.openAdmin()
        controller.updateAdmin { it.copy(modelId = "changed") }
        controller.requestReset()
        assertEquals("changed", controller.uiState.value.admin.modelId)
        assertTrue(controller.uiState.value.admin.resetConfirmation)
        controller.cancelReset()
        assertEquals("changed", controller.uiState.value.admin.modelId)
        controller.requestReset()
        controller.confirmReset()
        assertEquals("deepseek-v4-pro", controller.uiState.value.admin.modelId)
        assertEquals("qwen3.5-omni-flash", controller.uiState.value.admin.perceptionModelId)
    }

    @Test
    fun `activation timing starts interaction at the configured threshold`() {
        assertEquals(2_000, ADMIN_HOLD_MILLIS)
        assertEquals(1_000, ACTIVATION_HOLD_MILLIS)
        assertEquals(1_500, ACTIVATION_VISUAL_MILLIS)
        assertEquals(
            ACTIVATION_VISUAL_MILLIS * 2L,
            ACTIVATION_HOLD_MILLIS * 3L,
            "Conversation should start when the visual reaches two-thirds",
        )
    }

    @Test
    fun `start stays disabled through cooldown and rearms only at idle`() = runTest {
        val runtime = FakeConversationRuntime()
        val controller = controller(runtime)
        controller.bind(backgroundScope)
        val generation = SessionGeneration(2)
        val token = EffectToken(generation, TurnOrdinal(1), EffectId(9))

        runtime.mutableState.value = ConversationState.Cooldown(generation, 15_000, token)
        runCurrent()
        assertFalse(controller.uiState.value.startEnabled)

        runtime.mutableState.value = ConversationState.Idle(generation, hotwordArmed = true)
        runCurrent()
        assertTrue(controller.uiState.value.startEnabled)
    }

    @Test
    fun `capture status exposes listening and looking countdown durations`() = runTest {
        val runtime = FakeConversationRuntime()
        val controller = controller(runtime)
        controller.bind(backgroundScope)

        runtime.mutableState.value = captureState(
            """{"reply":"我在听，说吧。","mood":"neutral","end":false,"speak":true,"ear_action":null,"magic_audio":null,"next_input":{"mic_seconds":15,"camera":"off","camera_seconds":0,"prompt":"转写用户原话并提取必要意图。"}}""",
        )
        runCurrent()
        assertEquals(PrivacyIndicator.LISTENING, controller.uiState.value.indicator)
        assertEquals(15, controller.uiState.value.captureDurationSeconds)

        runtime.mutableState.value = captureState(
            """{"reply":"我也看一下动作。","mood":"neutral","end":false,"speak":true,"ear_action":null,"magic_audio":null,"next_input":{"mic_seconds":6,"camera":"video","camera_seconds":10,"prompt":"转写用户原话并描述可见动作，不推断身份。"}}""",
        )
        runCurrent()
        assertEquals(PrivacyIndicator.CAMERA, controller.uiState.value.indicator)
        assertEquals(10, controller.uiState.value.captureDurationSeconds)

        runtime.mutableState.value = ConversationState.Idle()
        runCurrent()
        assertNull(controller.uiState.value.captureDurationSeconds)
    }

    @Test
    fun `magic casting projects cue subtitles and normal replies remain unchanged`() = runTest {
        val runtime = FakeConversationRuntime()
        val controller = controller(runtime)
        controller.bind(backgroundScope)
        val mappings = mapOf(
            MagicAudio.MOEMOE to "Moe moe",
            MagicAudio.NYANYA to "Nya nya",
            MagicAudio.OISHIKUNARE to "Oishiku nare",
            MagicAudio.MOEMOEKYUUN to "Moe moe kyun",
        )

        mappings.forEach { (audio, subtitle) ->
            runtime.mutableState.value = playingMagicAudioState(audio)
            runCurrent()

            assertEquals(PrivacyIndicator.CASTING, controller.uiState.value.indicator)
            assertEquals(subtitle, controller.uiState.value.subtitle)
        }

        runtime.mutableState.value = speakingState("Normal reply")
        runCurrent()
        assertEquals(PrivacyIndicator.SPEAKING, controller.uiState.value.indicator)
        assertEquals("Normal reply", controller.uiState.value.subtitle)
    }

    @Test
    fun `cleanup recovery can only be retried from the admin surface`() = runTest {
        val runtime = FakeConversationRuntime()
        val controller = controller(runtime)
        controller.bind(backgroundScope)
        runtime.mutableState.value = ConversationState.ErrorRecovery(
            SessionGeneration(4),
            setOf("session_media"),
        )
        runCurrent()

        assertFalse(controller.uiState.value.startEnabled)
        controller.openAdmin()
        assertTrue(controller.uiState.value.admin.recoveryRequired)
        controller.retryCleanup()

        assertEquals(1, runtime.retryCount)
        assertFalse(controller.uiState.value.adminVisible)
    }

    private fun controller(
        runtime: FakeConversationRuntime = FakeConversationRuntime(),
        credentials: FakeCredentialRepository = FakeCredentialRepository(),
    ): StageController =
        StageController(runtime, FakeSettingsRepository(), FakeDiagnosticsRepository(), credentials)
}

private fun captureState(responseJson: String): ConversationState.Capturing {
    val starting = ConversationReducer.reduce(
        ConversationState.Idle(),
        ConversationEvent.ScreenStartRequested(nowMs = 1_000),
    ).state as ConversationState.Starting
    val requesting = ConversationReducer.reduce(
        starting,
        ConversationEvent.SessionPrepared(starting.prepareToken),
    ).state as ConversationState.RequestingTurn
    val speaking = ConversationReducer.reduce(
        requesting,
        ConversationEvent.TurnResponseReceived(requesting.requestToken, TurnResponseFactory.parse(responseJson)),
    ).state as ConversationState.Speaking
    return ConversationReducer.reduce(
        speaking,
        ConversationEvent.ReplyCompleted(speaking.playbackToken),
    ).state as ConversationState.Capturing
}

private fun playingMagicAudioState(audio: MagicAudio): ConversationState.PlayingMagicAudio {
    val response = TurnResponseFactory.parse(
        """{"reply":"Original reply","mood":"happy","end":false,"speak":true,"ear_action":null,"magic_audio":"${audio.name.lowercase()}","next_input":{"mic_seconds":3,"camera":"video","camera_seconds":3,"prompt":"Listen."}}""",
    )
    val speaking = advanceToSpeaking(response)
    return ConversationReducer.reduce(
        speaking,
        ConversationEvent.ReplyCompleted(speaking.playbackToken),
    ).state as ConversationState.PlayingMagicAudio
}

private fun speakingState(reply: String): ConversationState.Speaking = advanceToSpeaking(
    TurnResponseFactory.parse(
        """{"reply":"$reply","mood":"neutral","end":false,"speak":true,"ear_action":null,"magic_audio":null,"next_input":{"mic_seconds":3,"camera":"off","camera_seconds":0,"prompt":"Listen."}}""",
    ),
)

private fun advanceToSpeaking(response: TurnResponse): ConversationState.Speaking {
    val starting = ConversationReducer.reduce(
        ConversationState.Idle(),
        ConversationEvent.ScreenStartRequested(nowMs = 1_000),
    ).state as ConversationState.Starting
    val requesting = ConversationReducer.reduce(
        starting,
        ConversationEvent.SessionPrepared(starting.prepareToken),
    ).state as ConversationState.RequestingTurn
    return ConversationReducer.reduce(
        requesting,
        ConversationEvent.TurnResponseReceived(requesting.requestToken, response),
    ).state as ConversationState.Speaking
}

private class FakeConversationRuntime : ConversationRuntime {
    var retryCount = 0
    val started = MutableStateFlow<RuntimeConfiguration?>(null)
    val mutableState = MutableStateFlow<ConversationState>(ConversationState.Idle())
    override val state: StateFlow<ConversationState> = mutableState
    override val failure: StateFlow<RuntimeFailure?> = MutableStateFlow(null)
    override val trace: StateFlow<List<TraceEntry>> = MutableStateFlow(emptyList())

    override fun start(configuration: RuntimeConfiguration, trigger: SessionTrigger) {
        started.value = configuration
    }

    override fun cancel() = Unit

    override fun lifecycleStopped() = Unit

    override fun retryCleanup() {
        retryCount += 1
    }
}

private class FakeCredentialRepository(
    initial: ServiceCredentials = ServiceCredentials(),
) : CredentialRepository {
    private var credentials = initial
    private val mutableStatus = MutableStateFlow(
        CredentialStatus(initial.model.isNotEmpty(), initial.tts.isNotEmpty()),
    )
    override val status: Flow<CredentialStatus> = mutableStatus

    override suspend fun readForRuntime(): ServiceCredentials = credentials

    override suspend fun replace(credentials: ServiceCredentials) {
        this.credentials = credentials
        mutableStatus.value = CredentialStatus(credentials.model.isNotEmpty(), credentials.tts.isNotEmpty())
    }

    override suspend fun clear() {
        credentials = ServiceCredentials()
        mutableStatus.value = CredentialStatus()
    }
}

private class FakeSettingsRepository : OperatorSettingsRepository {
    private val mutableSettings = MutableStateFlow(OperatorSettings())
    override val settings: Flow<OperatorSettings> = mutableSettings

    override suspend fun save(settings: OperatorSettings) {
        mutableSettings.value = settings
    }

    override suspend fun clearAll() {
        mutableSettings.value = OperatorSettings()
    }
}

private class FakeDiagnosticsRepository : DiagnosticsRepository {
    private val mutableSnapshot = MutableStateFlow(DiagnosticSnapshot())
    override val snapshot: Flow<DiagnosticSnapshot> = mutableSnapshot

    override suspend fun recordSession(
        runtimeMode: StoredRuntimeMode,
        endpointHost: String,
        stateCategory: String,
        durationMs: Long,
        outcome: DiagnosticOutcome,
        fallbackDelta: Long,
        earState: DiagnosticDockState,
        directionState: DiagnosticDockState,
    ) = Unit

    override suspend fun clear() {
        mutableSnapshot.value = DiagnosticSnapshot()
    }
}
