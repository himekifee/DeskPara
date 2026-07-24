package ai.deskpara.waterbar.conversation

import android.content.res.AssetManager
import android.os.SystemClock
import ai.deskpara.waterbar.contracts.CameraInput
import ai.deskpara.waterbar.contracts.NextInput
import ai.deskpara.waterbar.domain.CapturePayload
import ai.deskpara.waterbar.domain.CloseReason
import ai.deskpara.waterbar.domain.HistoryEntry
import ai.deskpara.waterbar.domain.MediaKind
import ai.deskpara.waterbar.domain.MediaReference
import ai.deskpara.waterbar.domain.MonotonicClock
import ai.deskpara.waterbar.domain.SessionTrigger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class OfflineStory(
    val id: String,
    val turns: List<String>,
    val perceptions: List<String>,
)

class OfflineStoryCatalog(private val readAsset: (String) -> String) {
    fun load(id: String): OfflineStory {
        val root = Json.parseToJsonElement(readAsset("demo/$id-v1.json")).jsonObject
        require(root.keys == setOf("schema_version", "id", "turns", "perceptions"))
        require(root.getValue("schema_version").jsonPrimitive.int == 1)
        require(root.getValue("id").jsonPrimitive.content == id)
        val turns = root.requiredObjects("turns")
        val perceptions = root.requiredObjects("perceptions")
        require(turns.isNotEmpty())
        return OfflineStory(id, turns, perceptions)
    }

    private fun JsonObject.requiredObjects(key: String): List<String> =
        getValue(key).jsonArray.map { element ->
            require(element is JsonObject)
            element.toString()
        }
}

class OfflineStoryEnvironment(
    private val assetManager: AssetManager,
    hotword: HotwordPort = HotwordPort { emptyFlow() },
) {
    private val catalog = OfflineStoryCatalog { path -> assetManager.open(path).bufferedReader().use { it.readText() } }
    private var story: OfflineStory? = null
    private var turnIndex = 0
    private var perceptionIndex = 0

    val ports: ConversationEnvironment = ConversationEnvironment(
        clock = MonotonicClock(SystemClock::elapsedRealtime),
        timers = RealTimerPort(MonotonicClock(SystemClock::elapsedRealtime)),
        hotword = hotword,
        permissions = PermissionPort { PortResult.Success(Unit) },
        preparation = SessionPreparationPort(::prepare),
        turns = TurnPort(::turn),
        perception = PerceptionPort(::perceive),
        playback = object : PlaybackPort {
            override suspend fun play(reply: String): PortResult<Unit> {
                val name = if (turnIndex <= 1) "opening-placeholder.wav" else "fallback-placeholder.wav"
                val valid = runCatching {
                    assetManager.open("demo/$name").use { input ->
                        val header = ByteArray(12)
                        input.read(header) == header.size &&
                            header.copyOfRange(0, 4).decodeToString() == "RIFF" &&
                            header.copyOfRange(8, 12).decodeToString() == "WAVE"
                    }
                }.getOrDefault(false)
                if (!valid) return PortResult.Failure(RuntimeFailure.TTS_FAILED)
                delay(1_200)
                return PortResult.Success(Unit)
            }
        },
        capture = CapturePort(::capture),
        cleanup = CleanupPort(::cleanup),
        ears = LegacyEarPort { PortResult.Success(Unit) },
        direction = DirectionDockPort { PortResult.Success(DirectionObservation("unknown", 0)) },
    )

    private suspend fun prepare(
        configuration: RuntimeConfiguration,
        quietMode: Boolean,
        trigger: SessionTrigger,
    ): PortResult<Unit> {
        if (configuration.mode == RuntimeMode.LIVE) return PortResult.Failure(RuntimeFailure.LIVE_ADAPTER_UNAVAILABLE)
        val id = when {
            quietMode -> "quiet-no-speech"
            configuration.mode == RuntimeMode.DEMO -> "victory-heart-video"
            else -> "stress-meeting-water"
        }
        return runCatching {
            story = catalog.load(id)
            turnIndex = 0
            perceptionIndex = 0
        }.fold(
            onSuccess = { PortResult.Success(Unit) },
            onFailure = { PortResult.Failure(RuntimeFailure.PREPARATION_FAILED) },
        )
    }

    private suspend fun turn(history: List<HistoryEntry>, closingRequest: Boolean): PortResult<String> {
        val next = story?.turns?.getOrNull(turnIndex++)
            ?: return PortResult.Failure(RuntimeFailure.MODEL_FAILED)
        return PortResult.Success(next)
    }

    private suspend fun perceive(request: NextInput, media: List<MediaReference>): PortResult<String> {
        val next = story?.perceptions?.getOrNull(perceptionIndex++)
            ?: return PortResult.Failure(RuntimeFailure.PERCEPTION_FAILED)
        return PortResult.Success(next)
    }

    private suspend fun capture(request: NextInput): PortResult<CapturePayload> {
        val media = buildList {
            if (request.micSeconds > 0) add(MediaReference(MediaKind.AUDIO, "asset://demo/input.wav"))
            when (request.camera) {
                CameraInput.OFF -> Unit
                CameraInput.IMAGE -> add(MediaReference(MediaKind.IMAGE, "asset://demo/image.jpg"))
                CameraInput.VIDEO -> add(MediaReference(MediaKind.VIDEO, "asset://demo/heart.mp4"))
            }
        }
        return if (media.isEmpty()) PortResult.Failure(RuntimeFailure.CAPTURE_NO_INPUT)
        else PortResult.Success(CapturePayload(media))
    }

    private suspend fun cleanup(reason: CloseReason): PortResult<Set<String>> {
        story = null
        turnIndex = 0
        perceptionIndex = 0
        return PortResult.Success(emptySet())
    }
}

private class RealTimerPort(private val clock: MonotonicClock) : TimerPort {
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
