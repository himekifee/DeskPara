package ai.deskpara.waterbar

import ai.deskpara.waterbar.stage.AnimationRecipe
import ai.deskpara.waterbar.conversation.ConversationRuntime
import ai.deskpara.waterbar.conversation.RuntimeConfiguration
import ai.deskpara.waterbar.conversation.RuntimeFailure
import ai.deskpara.waterbar.conversation.TraceEntry
import ai.deskpara.waterbar.domain.ConversationState
import ai.deskpara.waterbar.domain.EffectId
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.SessionGeneration
import ai.deskpara.waterbar.domain.SessionTrigger
import ai.deskpara.waterbar.domain.TurnOrdinal
import ai.deskpara.waterbar.storage.DiagnosticDockState
import ai.deskpara.waterbar.storage.DiagnosticOutcome
import ai.deskpara.waterbar.storage.DiagnosticSnapshot
import ai.deskpara.waterbar.storage.DiagnosticsRepository
import ai.deskpara.waterbar.storage.OperatorSettings
import ai.deskpara.waterbar.storage.OperatorSettingsRepository
import ai.deskpara.waterbar.storage.StoredRuntimeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
        assertTrue(controller.uiState.value.sensitive)
        assertEquals(PrivacyIndicator.ORIENTING, controller.uiState.value.indicator)
        controller.stop()
        val idle = controller.uiState.value
        assertFalse(idle.active)
        assertFalse(idle.sensitive)
        assertEquals(AnimationRecipe.IDLE, idle.recipe)
        assertNull(idle.subtitle)
        assertNull(idle.waterName)
    }

    @Test
    fun `admin cannot open over capture and credential is destroyed on every exit`() {
        val controller = controller()
        controller.startFromScreen()
        controller.openAdmin()
        assertFalse(controller.uiState.value.adminVisible)
        controller.stop()
        controller.openAdmin()
        controller.updateAdmin { it.copy(credential = "sentinel-secret") }
        assertTrue(controller.uiState.value.sensitive)
        controller.closeAdmin()
        assertEquals("", controller.uiState.value.admin.credential)
        assertFalse(controller.uiState.value.sensitive)

        controller.openAdmin()
        controller.updateAdmin { it.copy(credential = "second-sentinel") }
        controller.onBackgrounded()
        assertEquals("", controller.uiState.value.admin.credential)
        assertFalse(controller.uiState.value.adminVisible)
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
        assertEquals("qwen3.5-omni-flash", controller.uiState.value.admin.modelId)
    }

    @Test
    fun `quiet mode is immediate and stable across stop`() {
        val controller = controller()
        controller.startFromScreen()
        controller.setQuiet(true)
        assertEquals(AnimationRecipe.QUIET, controller.uiState.value.recipe)
        controller.setQuiet(false)
        assertEquals(AnimationRecipe.ORIENTING, controller.uiState.value.recipe)
        controller.setQuiet(true)
        controller.stop()
        assertTrue(controller.uiState.value.quietMode)
        assertEquals(AnimationRecipe.IDLE, controller.uiState.value.recipe)
        assertEquals(2_000, ADMIN_HOLD_MILLIS)
    }

    @Test
    fun `start stays disabled through cooldown and rearms only at idle`() = runTest {
        val runtime = FakeConversationRuntime()
        val controller = controller(runtime)
        controller.bind(backgroundScope)
        val generation = SessionGeneration(2)
        val token = EffectToken(generation, TurnOrdinal(1), EffectId(9))

        runtime.mutableState.value = ConversationState.Cooldown(generation, 15_000, token, quietMode = false)
        runCurrent()
        assertFalse(controller.uiState.value.startEnabled)

        runtime.mutableState.value = ConversationState.Idle(generation, quietMode = false, hotwordArmed = true)
        runCurrent()
        assertTrue(controller.uiState.value.startEnabled)
    }

    @Test
    fun `cleanup recovery can only be retried from the admin surface`() = runTest {
        val runtime = FakeConversationRuntime()
        val controller = controller(runtime)
        controller.bind(backgroundScope)
        runtime.mutableState.value = ConversationState.ErrorRecovery(
            SessionGeneration(4),
            setOf("session_media"),
            quietMode = false,
        )
        runCurrent()

        assertFalse(controller.uiState.value.startEnabled)
        controller.openAdmin()
        assertTrue(controller.uiState.value.admin.recoveryRequired)
        controller.retryCleanup()

        assertEquals(1, runtime.retryCount)
        assertFalse(controller.uiState.value.adminVisible)
    }

    private fun controller(runtime: FakeConversationRuntime = FakeConversationRuntime()): StageController =
        StageController(runtime, FakeSettingsRepository(), FakeDiagnosticsRepository())
}

private class FakeConversationRuntime : ConversationRuntime {
    var retryCount = 0
    val mutableState = MutableStateFlow<ConversationState>(ConversationState.Idle())
    override val state: StateFlow<ConversationState> = mutableState
    override val failure: StateFlow<RuntimeFailure?> = MutableStateFlow(null)
    override val trace: StateFlow<List<TraceEntry>> = MutableStateFlow(emptyList())

    override fun start(configuration: RuntimeConfiguration, trigger: SessionTrigger) = Unit

    override fun setQuiet(enabled: Boolean) = Unit

    override fun cancel() = Unit

    override fun lifecycleStopped() = Unit

    override fun retryCleanup() {
        retryCount += 1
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
