package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.contracts.CameraInput
import ai.deskpara.waterbar.contracts.EarAction
import ai.deskpara.waterbar.contracts.NextInput
import ai.deskpara.waterbar.contracts.MagicAudio
import ai.deskpara.waterbar.domain.CapturePayload
import ai.deskpara.waterbar.domain.CloseReason
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.HistoryEntry
import ai.deskpara.waterbar.domain.MediaKind
import ai.deskpara.waterbar.domain.MediaReference
import ai.deskpara.waterbar.domain.MonotonicClock
import ai.deskpara.waterbar.domain.SessionTrigger
import java.util.ArrayDeque
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

class FakeConversationClock(startMs: Long = 0) : MonotonicClock {
    private var now = startMs

    override fun nowMs(): Long = now

    fun advanceBy(durationMs: Long) {
        require(durationMs >= 0)
        now += durationMs
    }

    fun advanceTo(targetMs: Long) {
        require(targetMs >= now)
        now = targetMs
    }
}

data class FakeStep<T>(
    val result: PortResult<T>,
    val delayMs: Long = 0,
)

class BoundedScript<T>(private val capacity: Int = 32) {
    private val steps = ArrayDeque<FakeStep<T>>()
    var overflowed: Boolean = false
        private set

    fun enqueue(step: FakeStep<T>): Boolean {
        if (steps.size >= capacity) {
            overflowed = true
            return false
        }
        steps.addLast(step)
        return true
    }

    suspend fun next(orElse: PortResult<T>): PortResult<T> {
        val step = if (steps.isEmpty()) FakeStep(orElse) else steps.removeFirst()
        if (step.delayMs > 0) delay(step.delayMs)
        return step.result
    }
}

class FakeHotwordPort : HotwordPort {
    private val flow = MutableSharedFlow<Long>(replay = 1, extraBufferCapacity = 8)

    override fun detections(): Flow<Long> = flow

    fun detect(nowMs: Long): Boolean = flow.tryEmit(nowMs)
}

class FakePermissionPort(
    var result: PortResult<Unit> = PortResult.Success(Unit),
) : PermissionPort {
    var requests: Int = 0
        private set

    override suspend fun ensureRequestedPermissions(): PortResult<Unit> {
        requests += 1
        return result
    }
}

class FakePreparationPort(
    var result: PortResult<Unit> = PortResult.Success(Unit),
) : SessionPreparationPort {
    var preparedMode: RuntimeMode? = null
        private set

    override suspend fun prepare(
        configuration: RuntimeConfiguration,
        trigger: SessionTrigger,
    ): PortResult<Unit> {
        preparedMode = configuration.mode
        return result
    }
}

class ScriptedTurnPort(capacity: Int = 32) : TurnPort {
    val script = BoundedScript<String>(capacity)
    var requests: Int = 0
        private set

    override suspend fun request(
        token: EffectToken,
        history: List<HistoryEntry>,
        closingRequest: Boolean,
    ): PortResult<String> {
        requests += 1
        return script.next(PortResult.Failure(RuntimeFailure.MODEL_FAILED))
    }
}

class ScriptedPerceptionPort(capacity: Int = 32) : PerceptionPort {
    val script = BoundedScript<String>(capacity)
    var requests: Int = 0
        private set

    override suspend fun perceive(
        token: EffectToken,
        request: NextInput,
        media: List<MediaReference>,
    ): PortResult<String> {
        requests += 1
        return script.next(PortResult.Failure(RuntimeFailure.PERCEPTION_FAILED))
    }
}

class FakePlaybackPort : PlaybackPort {
    val script = BoundedScript<Unit>()
    var plays: Int = 0
        private set
    var stops: Int = 0
        private set
    val magicAudio = mutableListOf<MagicAudio>()

    override suspend fun play(token: EffectToken, reply: String): PortResult<Unit> {
        plays += 1
        return script.next(PortResult.Success(Unit))
    }

    override suspend fun stop(): PortResult<Unit> {
        stops += 1
        return PortResult.Success(Unit)
    }

    override suspend fun playMagicAudio(token: EffectToken, audio: MagicAudio): PortResult<Unit> {
        magicAudio += audio
        return script.next(PortResult.Success(Unit))
    }
}

class FakeCapturePort : CapturePort {
    val script = BoundedScript<CapturePayload>()
    var captures: Int = 0
        private set

    override suspend fun capture(token: EffectToken, request: NextInput): PortResult<CapturePayload> {
        captures += 1
        val media = buildList {
            if (request.micSeconds > 0) add(MediaReference(MediaKind.AUDIO, "fake://audio.wav"))
            when (request.camera) {
                CameraInput.OFF -> Unit
                CameraInput.IMAGE -> add(MediaReference(MediaKind.IMAGE, "fake://image.jpg"))
                CameraInput.VIDEO -> add(MediaReference(MediaKind.VIDEO, "fake://video.mp4"))
            }
        }
        val fallback = if (media.isEmpty()) PortResult.Failure(RuntimeFailure.CAPTURE_NO_INPUT)
        else PortResult.Success(CapturePayload(media))
        return script.next(fallback)
    }
}

class FakeCleanupPort(
    var result: CleanupResult = CleanupResult.Succeeded,
) : CleanupPort {
    var cleanups: Int = 0
        private set

    override suspend fun cleanup(token: EffectToken, reason: CloseReason): CleanupResult {
        cleanups += 1
        return result
    }
}

class FakeTimerPort(private val clock: FakeConversationClock) : TimerPort {
    var fireSessionTimeout: Boolean = false
    var honorDelays: Boolean = false

    override suspend fun sessionDeadline(deadlineAtMs: Long): Long? {
        if (!fireSessionTimeout) return null
        if (honorDelays) delay((deadlineAtMs - clock.nowMs()).coerceAtLeast(0))
        clock.advanceTo(deadlineAtMs)
        return deadlineAtMs
    }

    override suspend fun replyDwell(durationMs: Long) {
        if (honorDelays) delay(durationMs)
        clock.advanceBy(durationMs)
    }

    override suspend fun cooldown(untilMs: Long): Long {
        if (honorDelays) delay((untilMs - clock.nowMs()).coerceAtLeast(0))
        clock.advanceTo(untilMs)
        return untilMs
    }
}

enum class FakeEarFault { NONE, DISCONNECT_BEFORE_WRITE, QUEUE_OVERFLOW, LATCHED_FAULT }

class FakeLegacyEarPort : LegacyEarPort {
    var fault: FakeEarFault = FakeEarFault.NONE
    var delayMs: Long = 0
    var preparations: Int = 0
        private set
    var completions: Int = 0
        private set
    var actionDelayMs: Long = 0
    val actions = mutableListOf<EarAction>()
    var actionCompletions: Int = 0
        private set

    override suspend fun prepareForSession(): PortResult<Unit> {
        preparations += 1
        if (delayMs > 0) delay(delayMs)
        completions += 1
        return when (fault) {
            FakeEarFault.NONE -> PortResult.Success(Unit)
            else -> PortResult.Failure(RuntimeFailure.PREPARATION_FAILED)
        }
    }

    override suspend fun playAction(action: EarAction): PortResult<Unit> {
        actions += action
        if (actionDelayMs > 0) delay(actionDelayMs)
        actionCompletions += 1
        return when (fault) {
            FakeEarFault.NONE -> PortResult.Success(Unit)
            else -> PortResult.Failure(RuntimeFailure.PREPARATION_FAILED)
        }
    }
}

enum class FakeDirectionFault { NONE, DISCONNECT_BEFORE_ACK, NACK, LOW_CONFIDENCE, QUEUE_OVERFLOW, LATCHED_FAULT }

class FakeDirectionDockPort : DirectionDockPort {
    var fault: FakeDirectionFault = FakeDirectionFault.NONE
    var delayMs: Long = 0
    var orientations: Int = 0
        private set
    var completions: Int = 0
        private set

    override suspend fun orientOnce(): PortResult<DirectionObservation> {
        orientations += 1
        if (delayMs > 0) delay(delayMs)
        completions += 1
        return when (fault) {
            FakeDirectionFault.NONE -> PortResult.Success(DirectionObservation("center", 92))
            FakeDirectionFault.LOW_CONFIDENCE -> PortResult.Success(DirectionObservation("unknown", 40))
            else -> PortResult.Failure(RuntimeFailure.PREPARATION_FAILED)
        }
    }
}

class FaultCapableFakeEnvironment(
    val clock: FakeConversationClock = FakeConversationClock(),
    val timers: FakeTimerPort = FakeTimerPort(clock),
    val hotword: FakeHotwordPort = FakeHotwordPort(),
    val permissions: FakePermissionPort = FakePermissionPort(),
    val preparation: FakePreparationPort = FakePreparationPort(),
    val turns: ScriptedTurnPort = ScriptedTurnPort(),
    val perception: ScriptedPerceptionPort = ScriptedPerceptionPort(),
    val playback: FakePlaybackPort = FakePlaybackPort(),
    val capture: FakeCapturePort = FakeCapturePort(),
    val cleanup: FakeCleanupPort = FakeCleanupPort(),
    val ears: FakeLegacyEarPort = FakeLegacyEarPort(),
    val direction: FakeDirectionDockPort = FakeDirectionDockPort(),
) {
    val ports = ConversationEnvironment(
        clock = clock,
        timers = timers,
        hotword = hotword,
        permissions = permissions,
        preparation = preparation,
        turns = turns,
        perception = perception,
        playback = playback,
        capture = capture,
        cleanup = cleanup,
        ears = ears,
        direction = direction,
    )
}
