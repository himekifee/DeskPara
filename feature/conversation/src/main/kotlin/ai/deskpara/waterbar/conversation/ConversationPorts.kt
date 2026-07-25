package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.contracts.EarAction
import ai.deskpara.waterbar.contracts.MagicAudio
import ai.deskpara.waterbar.contracts.NextInput
import ai.deskpara.waterbar.domain.CapturePayload
import ai.deskpara.waterbar.domain.CloseReason
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.HistoryEntry
import ai.deskpara.waterbar.domain.MediaReference
import ai.deskpara.waterbar.domain.MonotonicClock
import ai.deskpara.waterbar.domain.SessionTrigger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay

enum class RuntimeMode { OFFLINE, DEMO, LIVE }

data class RuntimeConfiguration(
    val mode: RuntimeMode,
    val modelBaseUrl: String = "",
    val modelId: String = "",
    val perceptionModelId: String = "",
    val credential: String = "",
    val ttsUrl: String = "https://deskpara.whitemirrors.ai/api/v1/tts",
    val ttsCredential: String = "",
) {
    fun isLiveConfigured(): Boolean =
        mode != RuntimeMode.LIVE ||
            (modelBaseUrl.startsWith("https://") && modelId.isNotBlank() && perceptionModelId.isNotBlank() &&
                credential.isNotBlank() &&
                ttsUrl.startsWith("https://"))
}

enum class RuntimeFailure {
    CONFIGURATION_REQUIRED,
    LIVE_ADAPTER_UNAVAILABLE,
    PERMISSION_DENIED,
    PREPARATION_FAILED,
    MODEL_TIMEOUT,
    MODEL_INVALID_PAYLOAD,
    MODEL_FAILED,
    TTS_TIMEOUT,
    TTS_FAILED,
    CAPTURE_DENIED,
    CAPTURE_NO_INPUT,
    CAPTURE_FAILED,
    PERCEPTION_TIMEOUT,
    PERCEPTION_INVALID_PAYLOAD,
    PERCEPTION_FAILED,
    CLEANUP_TIMEOUT,
}

sealed interface PortResult<out T> {
    data class Success<T>(val value: T) : PortResult<T>
    data class Failure(val reason: RuntimeFailure) : PortResult<Nothing>
}

fun interface HotwordPort {
    fun detections(): Flow<Long>
}

fun interface PermissionPort {
    suspend fun ensureRequestedPermissions(): PortResult<Unit>
}

fun interface SessionPreparationPort {
    suspend fun prepare(
        configuration: RuntimeConfiguration,
        trigger: SessionTrigger,
    ): PortResult<Unit>
}

fun interface TurnPort {
    suspend fun request(token: EffectToken, history: List<HistoryEntry>, closingRequest: Boolean): PortResult<String>
}

fun interface PerceptionPort {
    suspend fun perceive(token: EffectToken, request: NextInput, media: List<MediaReference>): PortResult<String>
}

fun interface PlaybackPort {
    suspend fun play(token: EffectToken, reply: String): PortResult<Unit>

    suspend fun playMagicAudio(token: EffectToken, audio: MagicAudio): PortResult<Unit> =
        PortResult.Failure(RuntimeFailure.TTS_FAILED)

    suspend fun stop(): PortResult<Unit> = PortResult.Success(Unit)
}

fun interface CapturePort {
    suspend fun capture(token: EffectToken, request: NextInput): PortResult<CapturePayload>
}

sealed interface CleanupResult {
    data object Succeeded : CleanupResult
    data class TimedOut(val remainingResourceKinds: Set<String>) : CleanupResult {
        init {
            require(remainingResourceKinds.isNotEmpty())
        }
    }
}

fun interface CleanupPort {
    suspend fun cleanup(token: EffectToken, reason: CloseReason): CleanupResult
}

fun interface MediaReleasePort {
    suspend fun release(media: List<MediaReference>): Set<String>

    companion object {
        val NONE = MediaReleasePort { emptySet() }
    }
}

interface TimerPort {
    suspend fun sessionDeadline(deadlineAtMs: Long): Long?

    suspend fun replyDwell(durationMs: Long)

    suspend fun cooldown(untilMs: Long): Long
}

class RealTimeTimerPort(private val clock: MonotonicClock) : TimerPort {
    override suspend fun sessionDeadline(deadlineAtMs: Long): Long {
        delay((deadlineAtMs - clock.nowMs()).coerceAtLeast(0))
        return clock.nowMs()
    }

    override suspend fun replyDwell(durationMs: Long) {
        delay(durationMs)
    }

    override suspend fun cooldown(untilMs: Long): Long {
        delay((untilMs - clock.nowMs()).coerceAtLeast(0))
        return clock.nowMs()
    }
}

fun interface LegacyEarPort {
    suspend fun prepareForSession(): PortResult<Unit>

    suspend fun playAction(action: EarAction): PortResult<Unit> = PortResult.Success(Unit)
}

data class DirectionObservation(val sector: String, val confidence: Int)

fun interface DirectionDockPort {
    suspend fun orientOnce(): PortResult<DirectionObservation>
}

data class ConversationEnvironment(
    val clock: MonotonicClock,
    val timers: TimerPort,
    val hotword: HotwordPort,
    val permissions: PermissionPort,
    val preparation: SessionPreparationPort,
    val turns: TurnPort,
    val perception: PerceptionPort,
    val playback: PlaybackPort,
    val capture: CapturePort,
    val cleanup: CleanupPort,
    val mediaRelease: MediaReleasePort = MediaReleasePort.NONE,
    val ears: LegacyEarPort,
    val direction: DirectionDockPort,
)
