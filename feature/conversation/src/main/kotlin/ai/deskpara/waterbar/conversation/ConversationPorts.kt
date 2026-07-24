package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.contracts.NextInput
import ai.deskpara.waterbar.domain.CapturePayload
import ai.deskpara.waterbar.domain.CloseReason
import ai.deskpara.waterbar.domain.HistoryEntry
import ai.deskpara.waterbar.domain.MediaReference
import ai.deskpara.waterbar.domain.MonotonicClock
import ai.deskpara.waterbar.domain.SessionTrigger
import kotlinx.coroutines.flow.Flow

enum class RuntimeMode { OFFLINE, DEMO, LIVE }

data class RuntimeConfiguration(
    val mode: RuntimeMode,
    val modelBaseUrl: String = "",
    val modelId: String = "",
    val credential: String = "",
) {
    fun isLiveConfigured(): Boolean =
        mode != RuntimeMode.LIVE ||
            (modelBaseUrl.startsWith("https://") && modelId.isNotBlank() && credential.isNotBlank())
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
        quietMode: Boolean,
        trigger: SessionTrigger,
    ): PortResult<Unit>
}

fun interface TurnPort {
    suspend fun request(history: List<HistoryEntry>, closingRequest: Boolean): PortResult<String>
}

fun interface PerceptionPort {
    suspend fun perceive(request: NextInput, media: List<MediaReference>): PortResult<String>
}

fun interface PlaybackPort {
    suspend fun play(reply: String): PortResult<Unit>

    suspend fun stop(): PortResult<Unit> = PortResult.Success(Unit)
}

fun interface CapturePort {
    suspend fun capture(request: NextInput): PortResult<CapturePayload>
}

fun interface CleanupPort {
    suspend fun cleanup(reason: CloseReason): PortResult<Set<String>>
}

interface TimerPort {
    suspend fun sessionDeadline(deadlineAtMs: Long): Long?

    suspend fun replyDwell(durationMs: Long)

    suspend fun cooldown(untilMs: Long): Long
}

fun interface LegacyEarPort {
    suspend fun prepareForSession(): PortResult<Unit>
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
    val ears: LegacyEarPort,
    val direction: DirectionDockPort,
)
