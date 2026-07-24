package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.contracts.ContractViolationException
import ai.deskpara.waterbar.contracts.PerceptionResultFactory
import ai.deskpara.waterbar.contracts.TurnResponseFactory
import ai.deskpara.waterbar.domain.CaptureFailureReason
import ai.deskpara.waterbar.domain.CloseReason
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
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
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

    fun retryCleanup() = Unit

    fun audioPermissionChanged(granted: Boolean) = Unit
}

class ConversationOrchestrator(
    private val scope: CoroutineScope,
    private val environment: ConversationEnvironment,
    initialQuietMode: Boolean = false,
    initialRecoveryResourceKinds: Set<String> = emptySet(),
) : ConversationRuntime, Closeable {
    private val events = Channel<ConversationEvent>(Channel.UNLIMITED)
    private val mutableState = MutableStateFlow<ConversationState>(
        ConversationState.Idle(quietMode = initialQuietMode, hotwordArmed = initialRecoveryResourceKinds.isEmpty()),
    )
    private val mutableFailure = MutableStateFlow<RuntimeFailure?>(null)
    private val mutableTrace = MutableStateFlow<List<TraceEntry>>(emptyList())
    private var configuration = RuntimeConfiguration(RuntimeMode.OFFLINE)
    private var quietMode = initialQuietMode
    private val effectJobs = mutableMapOf<EffectToken, Job>()
    private val terminalTokens = ConcurrentHashMap.newKeySet<EffectToken>()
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
        if (initialRecoveryResourceKinds.isNotEmpty()) {
            dispatch(ConversationEvent.StartupRecoveryRequired(initialRecoveryResourceKinds))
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

    override fun retryCleanup() = dispatch(ConversationEvent.RecoveryRequested)

    fun inject(event: ConversationEvent) = dispatch(event)

    override fun close() {
        effectJobs.values.forEach(Job::cancel)
        effectJobs.clear()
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
        val activeTokens = transition.state.activeEffectTokens()
        effectJobs.entries.removeAll { (token, job) ->
            (token !in activeTokens).also { obsolete -> if (obsolete) job.cancel() }
        }
        transition.effects.forEach { effect ->
            check(effect.token !in effectJobs) { "effect already started: ${effect.token}" }
            effectJobs[effect.token] = scope.launch { executeSafely(effect) }
        }
    }

    private suspend fun executeSafely(effect: ConversationEffect) {
        try {
            execute(effect)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            when (effect) {
                is ConversationEffect.PrepareSession -> terminal(effect.token, ConversationEvent.SessionPreparationFailed(effect.token))
                is ConversationEffect.ScheduleSessionTimeout -> terminal(effect.token, ConversationEvent.SessionTimedOut(effect.token))
                is ConversationEffect.RequestTurn -> terminal(
                    effect.token,
                    ConversationEvent.TurnRequestFailed(effect.token, TurnFailureReason.NETWORK),
                )
                is ConversationEffect.PlayReply, is ConversationEffect.StopPlaybackAndComplete -> terminal(
                    effect.token,
                    ConversationEvent.ReplyFailed(effect.token, PlaybackFailureReason.PLAYER_ERROR),
                )
                is ConversationEffect.WaitSilentReply -> terminal(
                    effect.token,
                    ConversationEvent.ReplyFailed(effect.token, PlaybackFailureReason.CANCELLED),
                )
                is ConversationEffect.CaptureInput -> terminal(
                    effect.token,
                    ConversationEvent.CaptureFailed(effect.token, CaptureFailureReason.DEVICE_ERROR),
                )
                is ConversationEffect.RequestPerception -> terminal(
                    effect.token,
                    ConversationEvent.PerceptionFailed(effect.token, PerceptionFailureReason.NETWORK),
                )
                is ConversationEffect.CleanupSession -> terminal(
                    effect.token,
                    ConversationEvent.CleanupFailedTimeout(effect.token, setOf("cleanup")),
                )
                is ConversationEffect.ScheduleCooldown -> terminal(
                    effect.token,
                    ConversationEvent.CooldownElapsed(effect.token, environment.clock.nowMs()),
                )
            }
        }
    }

    private suspend fun execute(effect: ConversationEffect) {
        when (effect) {
            is ConversationEffect.PrepareSession -> prepare(effect)
            is ConversationEffect.ScheduleSessionTimeout -> {
                environment.timers.sessionDeadline(effect.deadlineAtMs)?.let {
                    terminal(effect.token, ConversationEvent.SessionTimedOut(effect.token))
                }
            }
            is ConversationEffect.RequestTurn -> requestTurn(effect)
            is ConversationEffect.PlayReply -> play(effect)
            is ConversationEffect.WaitSilentReply -> {
                environment.timers.replyDwell(effect.durationMs)
                terminal(effect.token, ConversationEvent.ReplyCompleted(effect.token))
            }
            is ConversationEffect.StopPlaybackAndComplete -> {
                environment.playback.stop()
                terminal(effect.token, ConversationEvent.ReplyCompleted(effect.token))
            }
            is ConversationEffect.CaptureInput -> capture(effect)
            is ConversationEffect.RequestPerception -> perceive(effect)
            is ConversationEffect.CleanupSession -> cleanup(effect)
            is ConversationEffect.ScheduleCooldown -> {
                val nowMs = environment.timers.cooldown(effect.untilMs)
                terminal(effect.token, ConversationEvent.CooldownElapsed(effect.token, nowMs))
            }
        }
    }

    private suspend fun prepare(effect: ConversationEffect.PrepareSession) {
        if (!configuration.isLiveConfigured()) {
            fail(RuntimeFailure.CONFIGURATION_REQUIRED)
            terminal(effect.token, ConversationEvent.SessionPreparationFailed(effect.token))
            return
        }
        val prepared = environment.preparation.prepare(configuration, quietMode, effect.trigger)
        if (prepared is PortResult.Failure) {
            fail(prepared.reason)
            terminal(effect.token, ConversationEvent.SessionPreparationFailed(effect.token))
            return
        }
        val permission = environment.permissions.ensureRequestedPermissions()
        if (permission is PortResult.Failure) {
            fail(permission.reason)
            terminal(effect.token, ConversationEvent.SessionPreparationFailed(effect.token))
            return
        }
        if (environment.ears.prepareForSession() is PortResult.Failure) {
            dispatch(ConversationEvent.DockFailed(DockFailureReason.UNAVAILABLE))
        }
        if (environment.direction.orientOnce() is PortResult.Failure) {
            dispatch(ConversationEvent.DockFailed(DockFailureReason.UNAVAILABLE))
        }
        terminal(effect.token, ConversationEvent.SessionPrepared(effect.token))
    }

    private suspend fun requestTurn(effect: ConversationEffect.RequestTurn) {
        when (val result = environment.turns.request(effect.token, effect.history, effect.closingRequest)) {
            is PortResult.Success -> try {
                terminal(effect.token, ConversationEvent.TurnResponseReceived(effect.token, TurnResponseFactory.parse(result.value)))
            } catch (_: ContractViolationException) {
                fail(RuntimeFailure.MODEL_INVALID_PAYLOAD)
                terminal(effect.token, ConversationEvent.TurnRequestFailed(effect.token, TurnFailureReason.INVALID_RESPONSE))
            }
            is PortResult.Failure -> {
                fail(result.reason)
                terminal(effect.token, ConversationEvent.TurnRequestFailed(effect.token, result.reason.toTurnFailure()))
            }
        }
    }

    private suspend fun play(effect: ConversationEffect.PlayReply) {
        when (val result = environment.playback.play(effect.token, effect.reply)) {
            is PortResult.Success -> terminal(effect.token, ConversationEvent.ReplyCompleted(effect.token))
            is PortResult.Failure -> {
                fail(result.reason)
                terminal(effect.token, ConversationEvent.ReplyFailed(effect.token, result.reason.toPlaybackFailure()))
            }
        }
    }

    private suspend fun capture(effect: ConversationEffect.CaptureInput) {
        when (val result = environment.capture.capture(effect.token, effect.request)) {
            is PortResult.Success -> terminal(effect.token, ConversationEvent.CaptureCompleted(effect.token, result.value))
            is PortResult.Failure -> {
                fail(result.reason)
                terminal(effect.token, ConversationEvent.CaptureFailed(effect.token, result.reason.toCaptureFailure()))
            }
        }
    }

    private suspend fun perceive(effect: ConversationEffect.RequestPerception) {
        val result = try {
            environment.perception.perceive(effect.token, effect.request, effect.media)
        } finally {
            environment.mediaRelease.release(effect.media)
        }
        when (result) {
            is PortResult.Success -> try {
                terminal(effect.token, ConversationEvent.PerceptionCompleted(effect.token, PerceptionResultFactory.parse(result.value)))
            } catch (_: ContractViolationException) {
                fail(RuntimeFailure.PERCEPTION_INVALID_PAYLOAD)
                terminal(effect.token, ConversationEvent.PerceptionFailed(effect.token, PerceptionFailureReason.INVALID_RESPONSE))
            }
            is PortResult.Failure -> {
                fail(result.reason)
                terminal(effect.token, ConversationEvent.PerceptionFailed(effect.token, result.reason.toPerceptionFailure()))
            }
        }
    }

    private suspend fun cleanup(effect: ConversationEffect.CleanupSession) {
        configuration = configuration.copy(credential = "")
        when (val result = environment.cleanup.cleanup(effect.token, effect.reason)) {
            CleanupResult.Succeeded -> {
                if (effect.reason == CloseReason.CLEANUP_RECOVERY) {
                    mutableFailure.value = null
                }
                terminal(
                    effect.token,
                    ConversationEvent.CleanupSucceeded(effect.token, environment.clock.nowMs()),
                )
            }
            is CleanupResult.TimedOut -> {
                fail(RuntimeFailure.CLEANUP_TIMEOUT)
                terminal(effect.token, ConversationEvent.CleanupFailedTimeout(effect.token, result.remainingResourceKinds))
            }
        }
    }

    private fun terminal(token: EffectToken, event: ConversationEvent) {
        if (terminalTokens.add(token)) dispatch(event)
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
    is ConversationEvent.StartupRecoveryRequired -> "StartupRecoveryRequired"
    is ConversationEvent.CooldownElapsed -> "CooldownElapsed@${token.label()}"
    is ConversationEvent.HotwordDetected -> "HotwordDetected"
    is ConversationEvent.ScreenStartRequested -> "ScreenStartRequested"
    is ConversationEvent.QuietModeChanged -> "QuietModeChanged:${enabled}"
    is ConversationEvent.DockFailed -> "DockFailed:${reason.name}"
    ConversationEvent.UserCancelled -> "UserCancelled"
    ConversationEvent.LifecycleStopped -> "LifecycleStopped"
    ConversationEvent.RecoveryRequested -> "RecoveryRequested"
    ConversationEvent.PresenceDetected -> "PresenceDetected"
}

private fun ConversationState.label(): String = "${this::class.simpleName}@${generation.value}"

private fun ConversationState.activeEffectTokens(): Set<EffectToken> = when (this) {
    is ConversationState.Starting -> session.pendingEffects
    is ConversationState.RequestingTurn -> session.pendingEffects
    is ConversationState.Speaking -> session.pendingEffects
    is ConversationState.SilentReply -> session.pendingEffects
    is ConversationState.Capturing -> session.pendingEffects
    is ConversationState.Perceiving -> session.pendingEffects
    is ConversationState.ClosingCleanup -> setOf(cleanupToken)
    is ConversationState.Cooldown -> setOf(cooldownToken)
    is ConversationState.ErrorRecovery, is ConversationState.Idle -> emptySet()
}
