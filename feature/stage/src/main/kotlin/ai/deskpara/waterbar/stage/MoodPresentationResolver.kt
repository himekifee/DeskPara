package ai.deskpara.waterbar.stage

import ai.deskpara.waterbar.contracts.CameraInput
import ai.deskpara.waterbar.contracts.Mood
import ai.deskpara.waterbar.domain.ConversationState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
enum class AnimationRecipe {
    @SerialName("idle") IDLE,
    @SerialName("orienting") ORIENTING,
    @SerialName("listening") LISTENING,
    @SerialName("thinking") THINKING,
    @SerialName("camera_ready") CAMERA_READY,
    @SerialName("speaking_neutral") SPEAKING_NEUTRAL,
    @SerialName("speaking_grumpy") SPEAKING_GRUMPY,
    @SerialName("comfort") COMFORT,
    @SerialName("celebrate") CELEBRATE,
    @SerialName("quiet") QUIET,
    @SerialName("error") ERROR,
}

@Serializable
enum class SemanticEarAction {
    @SerialName("relax") RELAX,
    @SerialName("alert") ALERT,
    @SerialName("listen") LISTEN,
    @SerialName("happy") HAPPY,
    @SerialName("sleepy") SLEEPY,
    @SerialName("twitch") TWITCH,
    @SerialName("confused") CONFUSED,
}

enum class DirectionGaze { LEFT, CENTER, RIGHT }

enum class LockedDirection { LEFT, CENTER, RIGHT, UNKNOWN }

@Serializable
enum class PresentationDomainState {
    @SerialName("idle") IDLE,
    @SerialName("starting") STARTING,
    @SerialName("requesting_turn") REQUESTING_TURN,
    @SerialName("speaking") SPEAKING,
    @SerialName("silent_reply") SILENT_REPLY,
    @SerialName("capturing_audio") CAPTURING_AUDIO,
    @SerialName("capturing_visual") CAPTURING_VISUAL,
    @SerialName("capturing_audio_visual") CAPTURING_AUDIO_VISUAL,
    @SerialName("perceiving") PERCEIVING,
    @SerialName("closing_cleanup") CLOSING_CLEANUP,
    @SerialName("cooldown") COOLDOWN,
    @SerialName("error_recovery") ERROR_RECOVERY,
}

data class PresentationResolution(
    val recipe: AnimationRecipe,
    val earAction: SemanticEarAction,
    val gaze: DirectionGaze,
)

@Serializable
private data class MoodProfileDocument(
    val version: Int,
    @SerialName("default_gaze") val defaultGaze: DirectionGaze,
    val moods: Map<Mood, MoodProfile>,
    val overrides: Map<PresentationDomainState, PresentationOverride>,
)

@Serializable
private data class MoodProfile(
    @SerialName("resting_recipe") val restingRecipe: AnimationRecipe,
    @SerialName("speaking_recipe") val speakingRecipe: AnimationRecipe,
    @SerialName("ear_action") val earAction: SemanticEarAction,
)

@Serializable
private data class PresentationOverride(
    val recipe: AnimationRecipe,
    @SerialName("ear_action") val earAction: SemanticEarAction,
)

class MoodProfileException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

class MoodPresentationResolver private constructor(private val document: MoodProfileDocument) {
    fun resolve(
        mood: Mood,
        domainState: PresentationDomainState,
        lockedDirection: LockedDirection = LockedDirection.UNKNOWN,
    ): PresentationResolution {
        val profile = document.moods.getValue(mood)
        val override = document.overrides[domainState]
        val recipe = override?.recipe ?: when (domainState) {
            PresentationDomainState.SPEAKING -> profile.speakingRecipe
            else -> profile.restingRecipe
        }
        return PresentationResolution(
            recipe = recipe,
            earAction = override?.earAction ?: profile.earAction,
            gaze = when (lockedDirection) {
                LockedDirection.LEFT -> DirectionGaze.LEFT
                LockedDirection.CENTER -> DirectionGaze.CENTER
                LockedDirection.RIGHT -> DirectionGaze.RIGHT
                LockedDirection.UNKNOWN -> document.defaultGaze
            },
        )
    }

    fun resolve(
        mood: Mood,
        state: ConversationState,
        lockedDirection: LockedDirection = LockedDirection.UNKNOWN,
    ): PresentationResolution = resolve(mood, state.toPresentationDomainState(), lockedDirection)

    companion object {
        private val strictJson = Json {
            ignoreUnknownKeys = false
            coerceInputValues = false
            isLenient = false
            explicitNulls = false
        }

        fun parse(json: String): MoodPresentationResolver {
            val document = try {
                strictJson.decodeFromString<MoodProfileDocument>(json)
            } catch (error: SerializationException) {
                throw MoodProfileException("invalid mood profile", error)
            } catch (error: IllegalArgumentException) {
                throw MoodProfileException("invalid mood profile", error)
            }
            validate(document)
            return MoodPresentationResolver(document)
        }

        private fun validate(document: MoodProfileDocument) {
            if (document.version != 1) throw MoodProfileException("unsupported mood profile version")
            if (document.moods.keys != Mood.entries.toSet()) {
                throw MoodProfileException("mood profile must define every mood exactly once")
            }
            val requiredOverrides = PresentationDomainState.entries.toSet() -
                setOf(PresentationDomainState.IDLE, PresentationDomainState.SPEAKING)
            if (document.overrides.keys != requiredOverrides) {
                throw MoodProfileException("domain overrides must define the complete required state set")
            }
        }
    }
}

fun ConversationState.toPresentationDomainState(): PresentationDomainState = when (this) {
    is ConversationState.Idle -> PresentationDomainState.IDLE
    is ConversationState.Starting -> PresentationDomainState.STARTING
    is ConversationState.RequestingTurn -> PresentationDomainState.REQUESTING_TURN
    is ConversationState.Speaking -> PresentationDomainState.SPEAKING
    is ConversationState.PlayingMagicAudio -> PresentationDomainState.SPEAKING
    is ConversationState.SilentReply -> PresentationDomainState.SILENT_REPLY
    is ConversationState.Capturing -> when {
        request.micSeconds > 0 && request.camera != CameraInput.OFF -> PresentationDomainState.CAPTURING_AUDIO_VISUAL
        request.camera != CameraInput.OFF -> PresentationDomainState.CAPTURING_VISUAL
        else -> PresentationDomainState.CAPTURING_AUDIO
    }
    is ConversationState.Perceiving -> PresentationDomainState.PERCEIVING
    is ConversationState.ClosingCleanup -> PresentationDomainState.CLOSING_CLEANUP
    is ConversationState.Cooldown -> PresentationDomainState.COOLDOWN
    is ConversationState.ErrorRecovery -> PresentationDomainState.ERROR_RECOVERY
}
