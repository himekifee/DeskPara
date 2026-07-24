package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.contracts.ContractViolationException
import ai.deskpara.waterbar.contracts.PerceptionResultFactory
import ai.deskpara.waterbar.contracts.TurnResponseFactory
import ai.deskpara.waterbar.domain.CaptureFailureReason
import ai.deskpara.waterbar.domain.ConversationEffect
import ai.deskpara.waterbar.domain.ConversationEvent
import ai.deskpara.waterbar.domain.ConversationReducer
import ai.deskpara.waterbar.domain.ConversationState
import ai.deskpara.waterbar.domain.DockFailureReason
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.PerceptionFailureReason
import ai.deskpara.waterbar.domain.PlaybackFailureReason
import ai.deskpara.waterbar.domain.SessionTrigger
import ai.deskpara.waterbar.domain.TurnFailureReason
import java.io.Closeable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TraceEntry(
    val event: String,
    val state: String,
    val effects: List<String>,
) {
    fun serialize(): String = "$event -> $state [${effects.joinToString(",")}]"
}

interface ConversationRuntime {
    val state: StateFlow<ConversationState>
    val failure: StateFlow<RuntimeFailure?>
    val trace: StateFlow<List<TraceEntry>>

    fun start(configuration: RuntimeConfiguration, trigger: SessionTrigger = SessionTrigger.SCREEN)

    fun setQuiet(enabled: Boolean)

    fun cancel()

    fun lifecycleStopped()

    fun audioPermissionChanged(granted: Boolean) = Unit
}

class ConversationOrchestrator(
    private val scope: CoroutineScope,
    private val environment: ConversationEnvironment,
    initialQuietMode: Boolean = false,
) : ConversationRuntime, Closeable {
    private val events = Channel<ConversationEvent>(Channel.UNLIMITED)
    private val mutableState = MutableStateFlow<ConversationState>(ConversationState.Idle(quietMode = initialQuietMode))
    private val mutableFailure = MutableStateFlow<RuntimeFailure?>(null)
    private val mutableTrace = MutableStateFlow<List<TraceEntry>>(emptyList())
    private var configuration = RuntimeConfiguration(RuntimeMode.OFFLINE)
    private var quietMode = initialQuietMode
    private val actor: Job

    override val state: StateFlow<ConversationState> = mutableState.asStateFlow()
    override val failure: StateFlow<RuntimeFailure?> = mutableFailure.asStateFlow()
    override val trace: StateFlow<List<TraceEntry>> = mutableTrace.asStateFlow()

    init {
        actor = scope.launch {
            launch {
                environment.hotword.detections().collect { nowMs -> events.send(ConversationEvent.HotwordDetected(nowMs)) }
            }
            for (event in events) process(event)
        }
    }

    override fun start(configuration: RuntimeConfiguration, trigger: SessionTrigger) {
        if (mutableState.value is ConversationState.Idle) {
            this.configuration = configuration
            mutableFailure.value = null
            mutableTrace.value = emptyList()
        }
        val nowMs = environment.clock.nowMs()
        dispatch(
            if (trigger == SessionTrigger.HOTWORD) ConversationEvent.HotwordDetected(nowMs)
            else ConversationEvent.ScreenStartRequested(nowMs),
        )
    }

    override fun setQuiet(enabled: Boolean) {
        quietMode = enabled
        dispatch(ConversationEvent.QuietModeChanged(enabled))
    }

    override fun cancel() = dispatch(ConversationEvent.UserCancelled)

    override fun lifecycleStopped() = dispatch(ConversationEvent.LifecycleStopped)

    fun inject(event: ConversationEvent) = dispatch(event)

    override fun close() {
        events.close()
        actor.cancel()
    }

    private fun dispatch(event: ConversationEvent) {
        events.trySend(event).getOrThrow()
    }

    private fun process(event: ConversationEvent) {
        val transition = ConversationReducer.reduce(mutableState.value, event)
        mutableState.value = transition.state
        mutableTrace.update { entries ->
            entries + TraceEntry(event.label(), transition.state.label(), transition.effects.map(ConversationEffect::label))
        }
        transition.effects.forEach { effect -> scope.launch { execute(effect) } }
    }

    private suspend fun execute(effect: ConversationEffect) {
        when (effect) {
            is ConversationEffect.PrepareSession -> prepare(effect)
            is ConversationEffect.ScheduleSessionTimeout -> {
                environment.timers.sessionDeadline(effect.deadlineAtMs)?.let { dispatch(ConversationEvent.SessionTimedOut(effect.token)) }
            }
            is ConversationEffect.RequestTurn -> requestTurn(effect)
            is ConversationEffect.PlayReply -> play(effect)
            is ConversationEffect.WaitSilentReply -> {
                environment.timers.replyDwell(effect.durationMs)
                dispatch(ConversationEvent.ReplyCompleted(effect.token))
            }
            is ConversationEffect.StopPlaybackAndComplete -> {
                environment.playback.stop()
                dispatch(ConversationEvent.ReplyCompleted(effect.token))
            }
            is ConversationEffect.CaptureInput -> capture(effect)
            is ConversationEffect.RequestPerception -> perceive(effect)
            is ConversationEffect.CleanupSession -> cleanup(effect)
            is ConversationEffect.ScheduleCooldown -> {
                val nowMs = environment.timers.cooldown(effect.untilMs)
                dispatch(ConversationEvent.CooldownElapsed(effect.token, nowMs))
            }
        }
    }

    private suspend fun prepare(effect: ConversationEffect.PrepareSession) {
        if (!configuration.isLiveConfigured()) {
            fail(RuntimeFailure.CONFIGURATION_REQUIRED)
            dispatch(ConversationEvent.SessionPreparationFailed(effect.token))
            return
        }
        val permission = environment.permissions.ensureRequestedPermissions()
        if (permission is PortResult.Failure) {
            fail(permission.reason)
            dispatch(ConversationEvent.SessionPreparationFailed(effect.token))
            return
        }
        if (environment.ears.prepareForSession() is PortResult.Failure) {
            dispatch(ConversationEvent.DockFailed(DockFailureReason.UNAVAILABLE))
        }
        if (environment.direction.orientOnce() is PortResult.Failure) {
            dispatch(ConversationEvent.DockFailed(DockFailureReason.UNAVAILABLE))
        }
        when (val prepared = environment.preparation.prepare(configuration, quietMode, effect.trigger)) {
            is PortResult.Success -> dispatch(ConversationEvent.SessionPrepared(effect.token))
            is PortResult.Failure -> {
                fail(prepared.reason)
                dispatch(ConversationEvent.SessionPreparationFailed(effect.token))
            }
        }
    }

    private suspend fun requestTurn(effect: ConversationEffect.RequestTurn) {
        when (val result = environment.turns.request(effect.history, effect.closingRequest)) {
            is PortResult.Success -> try {
                dispatch(ConversationEvent.TurnResponseReceived(effect.token, TurnResponseFactory.parse(result.value)))
            } catch (_: ContractViolationException) {
                fail(RuntimeFailure.MODEL_INVALID_PAYLOAD)
                dispatch(ConversationEvent.TurnRequestFailed(effect.token, TurnFailureReason.INVALID_RESPONSE))
            }
            is PortResult.Failure -> {
                fail(result.reason)
                dispatch(ConversationEvent.TurnRequestFailed(effect.token, result.reason.toTurnFailure()))
            }
        }
    }

    private suspend fun play(effect: ConversationEffect.PlayReply) {
        when (val result = environment.playback.play(effect.reply)) {
            is PortResult.Success -> dispatch(ConversationEvent.ReplyCompleted(effect.token))
            is PortResult.Failure -> {
                fail(result.reason)
                dispatch(ConversationEvent.ReplyFailed(effect.token, result.reason.toPlaybackFailure()))
            }
        }
    }

    private suspend fun capture(effect: ConversationEffect.CaptureInput) {
        when (val result = environment.capture.capture(effect.request)) {
            is PortResult.Success -> dispatch(ConversationEvent.CaptureCompleted(effect.token, result.value))
            is PortResult.Failure -> {
                fail(result.reason)
                dispatch(ConversationEvent.CaptureFailed(effect.token, result.reason.toCaptureFailure()))
            }
        }
    }

    private suspend fun perceive(effect: ConversationEffect.RequestPerception) {
        when (val result = environment.perception.perceive(effect.request, effect.media)) {
            is PortResult.Success -> try {
                dispatch(ConversationEvent.PerceptionCompleted(effect.token, PerceptionResultFactory.parse(result.value)))
            } catch (_: ContractViolationException) {
                fail(RuntimeFailure.PERCEPTION_INVALID_PAYLOAD)
                dispatch(ConversationEvent.PerceptionFailed(effect.token, PerceptionFailureReason.INVALID_RESPONSE))
            }
            is PortResult.Failure -> {
                fail(result.reason)
                dispatch(ConversationEvent.PerceptionFailed(effect.token, result.reason.toPerceptionFailure()))
            }
        }
    }

    private suspend fun cleanup(effect: ConversationEffect.CleanupSession) {
        configuration = configuration.copy(credential = "")
        when (val result = environment.cleanup.cleanup(effect.reason)) {
            is PortResult.Success -> dispatch(ConversationEvent.CleanupSucceeded(effect.token, environment.clock.nowMs()))
            is PortResult.Failure -> {
                fail(result.reason)
                dispatch(ConversationEvent.CleanupFailedTimeout(effect.token, setOf("offline_runtime")))
            }
        }
    }

    private fun fail(reason: RuntimeFailure) {
        mutableFailure.value = reason
    }
}

private fun RuntimeFailure.toTurnFailure(): TurnFailureReason = when (this) {
    RuntimeFailure.CONFIGURATION_REQUIRED, RuntimeFailure.LIVE_ADAPTER_UNAVAILABLE -> TurnFailureReason.CONFIGURATION_REQUIRED
    RuntimeFailure.MODEL_TIMEOUT -> TurnFailureReason.TIMEOUT
    RuntimeFailure.MODEL_INVALID_PAYLOAD -> TurnFailureReason.INVALID_RESPONSE
    else -> TurnFailureReason.NETWORK
}

private fun RuntimeFailure.toPlaybackFailure(): PlaybackFailureReason = when (this) {
    RuntimeFailure.TTS_TIMEOUT -> PlaybackFailureReason.TIMEOUT
    else -> PlaybackFailureReason.PLAYER_ERROR
}

private fun RuntimeFailure.toCaptureFailure(): CaptureFailureReason = when (this) {
    RuntimeFailure.CAPTURE_DENIED, RuntimeFailure.PERMISSION_DENIED -> CaptureFailureReason.PERMISSION_DENIED
    RuntimeFailure.CAPTURE_NO_INPUT -> CaptureFailureReason.NO_INPUT
    else -> CaptureFailureReason.DEVICE_ERROR
}

private fun RuntimeFailure.toPerceptionFailure(): PerceptionFailureReason = when (this) {
    RuntimeFailure.PERCEPTION_TIMEOUT -> PerceptionFailureReason.TIMEOUT
    RuntimeFailure.PERCEPTION_INVALID_PAYLOAD -> PerceptionFailureReason.INVALID_RESPONSE
    else -> PerceptionFailureReason.NETWORK
}

private fun EffectToken.label(): String = "${generation.value}:${turn.value}:${effectId.value}"

private fun ConversationEffect.label(): String = "${this::class.simpleName}@${token.label()}"

private fun ConversationEvent.label(): String = when (this) {
    is ConversationEvent.SessionPrepared -> "SessionPrepared@${token.label()}"
    is ConversationEvent.SessionPreparationFailed -> "SessionPreparationFailed@${token.label()}"
    is ConversationEvent.TurnResponseReceived -> "TurnResponseReceived@${token.label()}"
    is ConversationEvent.TurnRequestFailed -> "TurnRequestFailed:${reason.name}@${token.label()}"
    is ConversationEvent.ReplyCompleted -> "ReplyCompleted@${token.label()}"
    is ConversationEvent.ReplyFailed -> "ReplyFailed:${reason.name}@${token.label()}"
    is ConversationEvent.CaptureCompleted -> "CaptureCompleted@${token.label()}"
    is ConversationEvent.CaptureFailed -> "CaptureFailed:${reason.name}@${token.label()}"
    is ConversationEvent.PerceptionCompleted -> "PerceptionCompleted@${token.label()}"
    is ConversationEvent.PerceptionFailed -> "PerceptionFailed:${reason.name}@${token.label()}"
    is ConversationEvent.SessionTimedOut -> "SessionTimedOut@${token.label()}"
    is ConversationEvent.CleanupSucceeded -> "CleanupSucceeded@${token.label()}"
    is ConversationEvent.CleanupFailedTimeout -> "CleanupFailedTimeout@${token.label()}"
    is ConversationEvent.CooldownElapsed -> "CooldownElapsed@${token.label()}"
    is ConversationEvent.HotwordDetected -> "HotwordDetected"
    is ConversationEvent.ScreenStartRequested -> "ScreenStartRequested"
    is ConversationEvent.QuietModeChanged -> "QuietModeChanged:${enabled}"
    is ConversationEvent.DockFailed -> "DockFailed:${reason.name}"
    ConversationEvent.UserCancelled -> "UserCancelled"
    ConversationEvent.LifecycleStopped -> "LifecycleStopped"
    ConversationEvent.PresenceDetected -> "PresenceDetected"
}

private fun ConversationState.label(): String = "${this::class.simpleName}@${generation.value}"
