package ai.deskpara.waterbar.domain

import ai.deskpara.waterbar.contracts.CameraInput
import ai.deskpara.waterbar.contracts.EarAction
import ai.deskpara.waterbar.contracts.MagicAudio
import ai.deskpara.waterbar.contracts.Mood
import ai.deskpara.waterbar.contracts.NextInput
import ai.deskpara.waterbar.contracts.PerceptionResult
import ai.deskpara.waterbar.contracts.TurnResponse

@JvmInline
value class SessionGeneration(val value: Long) {
    init {
        require(value >= 0)
    }

    fun next(): SessionGeneration = SessionGeneration(value + 1)
}

@JvmInline
value class TurnOrdinal(val value: Int) {
    init {
        require(value in 0..DomainModule.MAX_TURNS)
    }
}

@JvmInline
value class EffectId(val value: Long) {
    init {
        require(value > 0)
    }
}

data class EffectToken(
    val generation: SessionGeneration,
    val turn: TurnOrdinal,
    val effectId: EffectId,
)

enum class SessionTrigger { HOTWORD, SCREEN }

enum class CloseReason {
    COMPLETED,
    USER_CANCELLED,
    LIFECYCLE_STOPPED,
    SESSION_TIMEOUT,
    START_FAILED,
    CLEANUP_RECOVERY,
}

enum class TurnFailureReason { NETWORK, TIMEOUT, INVALID_RESPONSE, CONFIGURATION_REQUIRED, CANCELLED }

enum class CaptureFailureReason { PERMISSION_DENIED, NO_INPUT, DEVICE_ERROR, PARTIAL, CANCELLED }

enum class PerceptionFailureReason { NETWORK, TIMEOUT, INVALID_RESPONSE, MEDIA_REJECTED, CANCELLED }

enum class PlaybackFailureReason { TIMEOUT, AUDIO_FOCUS, PLAYER_ERROR, CANCELLED }

enum class DockFailureReason { UNAVAILABLE, DISCONNECTED, PROTOCOL, FAULT }

enum class MediaKind { AUDIO, IMAGE, VIDEO }

data class MediaReference(val kind: MediaKind, val opaquePath: String) {
    init {
        require(opaquePath.isNotBlank())
    }
}

data class CapturePayload(val media: List<MediaReference>) {
    init {
        require(media.isNotEmpty())
        require(media.map(MediaReference::kind).distinct().size == media.size)
    }
}

sealed interface HistoryEntry {
    data class AssistantTurn(
        val reply: String,
        val mood: Mood,
        val ended: Boolean,
        val earAction: EarAction?,
        val magicAudio: MagicAudio?,
    ) : HistoryEntry

    data class Observation(
        val status: String,
        val observation: String,
        val confidence: Double,
    ) : HistoryEntry
}

@ConsistentCopyVisibility
data class ActiveSession internal constructor(
    val generation: SessionGeneration,
    val startedAtMs: Long,
    val deadlineAtMs: Long,
    val turn: TurnOrdinal,
    val nextEffectId: Long,
    val pendingEffects: Set<EffectToken>,
    val timeoutToken: EffectToken,
    val cameraCaptures: Int,
    val closingOpportunityUsed: Boolean,
    val history: List<HistoryEntry>,
    val media: List<MediaReference>,
) {
    init {
        require(deadlineAtMs - startedAtMs == DomainModule.SESSION_DURATION_MS)
        require(nextEffectId > 0)
        require(cameraCaptures in 0..DomainModule.MAX_CAMERA_CAPTURES)
        require(timeoutToken.generation == generation)
        require(timeoutToken in pendingEffects)
        require(pendingEffects.all { it.generation == generation })
    }

    fun accepts(token: EffectToken): Boolean = token in pendingEffects
}

sealed interface ConversationState {
    val generation: SessionGeneration

    data class Idle(
        override val generation: SessionGeneration = SessionGeneration(0),
        val hotwordArmed: Boolean = true,
    ) : ConversationState

    data class Starting(
        val session: ActiveSession,
        val trigger: SessionTrigger,
        val prepareToken: EffectToken,
    ) : ConversationState {
        override val generation: SessionGeneration = session.generation
    }

    data class RequestingTurn(
        val session: ActiveSession,
        val requestToken: EffectToken,
        val closingRequest: Boolean,
    ) : ConversationState {
        override val generation: SessionGeneration = session.generation
    }

    data class Speaking(
        val session: ActiveSession,
        val response: TurnResponse,
        val playbackToken: EffectToken,
    ) : ConversationState {
        override val generation: SessionGeneration = session.generation
    }

    data class SilentReply(
        val session: ActiveSession,
        val response: TurnResponse,
        val dwellToken: EffectToken,
    ) : ConversationState {
        override val generation: SessionGeneration = session.generation
    }

    data class PlayingMagicAudio(
        val session: ActiveSession,
        val response: TurnResponse,
        val playbackToken: EffectToken,
    ) : ConversationState {
        override val generation: SessionGeneration = session.generation
    }

    data class Capturing(
        val session: ActiveSession,
        val request: NextInput,
        val captureToken: EffectToken,
    ) : ConversationState {
        override val generation: SessionGeneration = session.generation
    }

    data class Perceiving(
        val session: ActiveSession,
        val request: NextInput,
        val perceptionToken: EffectToken,
    ) : ConversationState {
        override val generation: SessionGeneration = session.generation
    }

    /** This state deliberately contains no history, reply, prompt, or media reference. */
    data class ClosingCleanup(
        override val generation: SessionGeneration,
        val reason: CloseReason,
        val cleanupToken: EffectToken,
    ) : ConversationState

    data class Cooldown(
        override val generation: SessionGeneration,
        val untilMs: Long,
        val cooldownToken: EffectToken,
    ) : ConversationState

    data class ErrorRecovery(
        override val generation: SessionGeneration,
        val remainingResourceKinds: Set<String>,
        val nextEffectId: Long = 1,
    ) : ConversationState
}

sealed interface ConversationEvent {
    data class HotwordDetected(val nowMs: Long) : ConversationEvent
    data class ScreenStartRequested(val nowMs: Long) : ConversationEvent
    data class SessionPrepared(val token: EffectToken) : ConversationEvent
    data class SessionPreparationFailed(val token: EffectToken) : ConversationEvent
    data class TurnResponseReceived(val token: EffectToken, val response: TurnResponse) : ConversationEvent
    data class TurnRequestFailed(val token: EffectToken, val reason: TurnFailureReason) : ConversationEvent
    data class ReplyCompleted(val token: EffectToken) : ConversationEvent
    data class ReplyFailed(val token: EffectToken, val reason: PlaybackFailureReason) : ConversationEvent
    data class MagicAudioCompleted(val token: EffectToken) : ConversationEvent
    data class MagicAudioFailed(val token: EffectToken, val reason: PlaybackFailureReason) : ConversationEvent
    data class CaptureCompleted(val token: EffectToken, val payload: CapturePayload) : ConversationEvent
    data class CaptureFailed(val token: EffectToken, val reason: CaptureFailureReason) : ConversationEvent
    data class PerceptionCompleted(val token: EffectToken, val result: PerceptionResult) : ConversationEvent
    data class PerceptionFailed(val token: EffectToken, val reason: PerceptionFailureReason) : ConversationEvent
    data class SessionTimedOut(val token: EffectToken) : ConversationEvent
    data class CooldownElapsed(val token: EffectToken, val nowMs: Long) : ConversationEvent
    data class CleanupSucceeded(val token: EffectToken, val nowMs: Long) : ConversationEvent
    data class CleanupFailedTimeout(val token: EffectToken, val remainingResourceKinds: Set<String>) : ConversationEvent
    data class StartupRecoveryRequired(val remainingResourceKinds: Set<String>) : ConversationEvent
    data object RecoveryRequested : ConversationEvent
    data object UserCancelled : ConversationEvent
    data object LifecycleStopped : ConversationEvent
    data class DockFailed(val reason: DockFailureReason) : ConversationEvent
    data object PresenceDetected : ConversationEvent
}

sealed interface ConversationEffect {
    val token: EffectToken

    data class PrepareSession(override val token: EffectToken, val trigger: SessionTrigger) : ConversationEffect
    data class ScheduleSessionTimeout(override val token: EffectToken, val deadlineAtMs: Long) : ConversationEffect
    data class RequestTurn(
        override val token: EffectToken,
        val history: List<HistoryEntry>,
        val closingRequest: Boolean,
    ) : ConversationEffect

    data class PlayReply(
        override val token: EffectToken,
        val reply: String,
        val earAction: EarAction?,
    ) : ConversationEffect
    data class WaitSilentReply(
        override val token: EffectToken,
        val durationMs: Long,
        val earAction: EarAction?,
    ) : ConversationEffect
    data class PlayMagicAudio(
        override val token: EffectToken,
        val audio: MagicAudio,
    ) : ConversationEffect
    data class CaptureInput(override val token: EffectToken, val request: NextInput) : ConversationEffect
    data class RequestPerception(
        override val token: EffectToken,
        val request: NextInput,
        val media: List<MediaReference>,
    ) : ConversationEffect

    data class CleanupSession(override val token: EffectToken, val reason: CloseReason) : ConversationEffect
    data class ScheduleCooldown(override val token: EffectToken, val untilMs: Long) : ConversationEffect
}

data class Transition(
    val state: ConversationState,
    val effects: List<ConversationEffect> = emptyList(),
)

fun interface MonotonicClock {
    fun nowMs(): Long
}

class VirtualClock(startMs: Long = 0) : MonotonicClock {
    private var currentMs = startMs

    override fun nowMs(): Long = currentMs

    fun advanceBy(durationMs: Long) {
        require(durationMs >= 0)
        currentMs += durationMs
    }
}

internal fun NextInput.requestsCamera(): Boolean = camera != CameraInput.OFF
