package ai.deskpara.waterbar.contracts

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
enum class Mood {
    @SerialName("neutral")
    NEUTRAL,

    @SerialName("annoyed_cute")
    ANNOYED_CUTE,

    @SerialName("soft")
    SOFT,

    @SerialName("happy")
    HAPPY,

    @SerialName("quiet")
    QUIET,

    @SerialName("confused")
    CONFUSED,

    @SerialName("supportive")
    SUPPORTIVE,
}

@Serializable
enum class CameraInput {
    @SerialName("off")
    OFF,

    @SerialName("image")
    IMAGE,

    @SerialName("video")
    VIDEO,
}

@Serializable
enum class MagicAudio {
    @SerialName("moemoe")
    MOEMOE,

    @SerialName("nyanya")
    NYANYA,

    @SerialName("oishikunare")
    OISHIKUNARE,

    @SerialName("moemoekyuun")
    MOEMOEKYUUN,
}

@Serializable
enum class EarAction {
    @SerialName("happy") HAPPY,
    @SerialName("excited") EXCITED,
    @SerialName("curious") CURIOUS,
    @SerialName("alert") ALERT,
    @SerialName("listen") LISTEN,
    @SerialName("shy") SHY,
    @SerialName("mood_idle_a") MOOD_IDLE_A,
    @SerialName("mood_idle_b") MOOD_IDLE_B,
    @SerialName("mood_idle_c") MOOD_IDLE_C,
    @SerialName("mood_listen_a") MOOD_LISTEN_A,
    @SerialName("mood_listen_b") MOOD_LISTEN_B,
    @SerialName("mood_listen_c") MOOD_LISTEN_C,
    @SerialName("mood_look_a") MOOD_LOOK_A,
    @SerialName("mood_look_b") MOOD_LOOK_B,
    @SerialName("mood_look_c") MOOD_LOOK_C,
    @SerialName("mood_think_a") MOOD_THINK_A,
    @SerialName("mood_think_b") MOOD_THINK_B,
    @SerialName("mood_think_c") MOOD_THINK_C,
    @SerialName("mood_talk_a") MOOD_TALK_A,
    @SerialName("mood_talk_b") MOOD_TALK_B,
    @SerialName("mood_talk_c") MOOD_TALK_C,
    @SerialName("mood_happy_a") MOOD_HAPPY_A,
    @SerialName("mood_happy_b") MOOD_HAPPY_B,
    @SerialName("mood_happy_c") MOOD_HAPPY_C,
    @SerialName("mood_angry_a") MOOD_ANGRY_A,
    @SerialName("mood_angry_b") MOOD_ANGRY_B,
    @SerialName("mood_angry_c") MOOD_ANGRY_C,
    @SerialName("mood_confuse_a") MOOD_CONFUSE_A,
    @SerialName("mood_confuse_b") MOOD_CONFUSE_B,
    @SerialName("mood_confuse_c") MOOD_CONFUSE_C,
}

@Serializable
data class NextInputDto(
    @SerialName("mic_seconds") val micSeconds: Int,
    val camera: CameraInput,
    @SerialName("camera_seconds") val cameraSeconds: Int,
    val prompt: String,
)

@Serializable
data class TurnResponseDto(
    val reply: String,
    val mood: Mood,
    val end: Boolean,
    val speak: Boolean,
    @SerialName("ear_action") val earAction: EarAction?,
    @SerialName("magic_audio") val magicAudio: MagicAudio?,
    @SerialName("next_input") val nextInput: NextInputDto?,
)

@ConsistentCopyVisibility
data class NextInput internal constructor(
    val micSeconds: Int,
    val camera: CameraInput,
    val cameraSeconds: Int,
    val prompt: String,
)

@ConsistentCopyVisibility
data class TurnResponse internal constructor(
    val reply: String,
    val mood: Mood,
    val end: Boolean,
    val speak: Boolean,
    val earAction: EarAction?,
    val magicAudio: MagicAudio?,
    val nextInput: NextInput?,
)

object TurnResponseFactory {
    fun parse(json: String): TurnResponse {
        val dto = try {
            StrictJsonShape.requireTurn(json)
            ContractJson.strict.decodeFromString(TurnResponseDto.serializer(), json)
        } catch (error: ContractViolationException) {
            throw error
        } catch (error: SerializationException) {
            throw ContractViolationException(TURN_CONTRACT, "invalid_json", error)
        } catch (error: IllegalArgumentException) {
            throw ContractViolationException(TURN_CONTRACT, "invalid_json", error)
        }
        return create(dto)
    }

    fun create(dto: TurnResponseDto): TurnResponse {
        val nextInput = dto.nextInput?.let(::validateNextInput)
        if (dto.end) {
            requireContract(nextInput == null, "terminal_next_input")
            requireContract(dto.magicAudio == null, "terminal_magic_audio")
        } else {
            val activeNextInput = nextInput
                ?: throw ContractViolationException(TURN_CONTRACT, "nonterminal_next_input")
            requireContract(
                activeNextInput.micSeconds > 0 || activeNextInput.camera != CameraInput.OFF,
                "nonterminal_sensor",
            )
            if (dto.magicAudio != null) {
                requireContract(activeNextInput.micSeconds > 0, "magic_audio_mic")
                requireContract(activeNextInput.camera == CameraInput.VIDEO, "magic_audio_camera")
            }
        }

        return TurnResponse(
            reply = dto.reply,
            mood = dto.mood,
            end = dto.end,
            speak = dto.speak,
            earAction = dto.earAction,
            magicAudio = dto.magicAudio,
            nextInput = nextInput,
        )
    }

    private fun validateNextInput(dto: NextInputDto): NextInput {
        requireContract(dto.micSeconds in 0..15, "mic_seconds")
        when (dto.camera) {
            CameraInput.OFF, CameraInput.IMAGE -> requireContract(dto.cameraSeconds == 0, "camera_seconds")
            CameraInput.VIDEO -> requireContract(dto.cameraSeconds in 1..10, "camera_seconds")
        }
        requireContract(dto.prompt.isNotBlank(), "prompt_blank")
        requireContract(dto.prompt.codePointLength() <= MAX_PROMPT_LENGTH, "prompt_length")
        requireContract(FORBIDDEN_PROMPT_PATTERNS.none { it.containsMatchIn(dto.prompt) }, "prompt_content")
        return NextInput(dto.micSeconds, dto.camera, dto.cameraSeconds, dto.prompt)
    }

    private fun requireContract(condition: Boolean, rule: String) {
        if (!condition) throw ContractViolationException(TURN_CONTRACT, rule)
    }

    private const val TURN_CONTRACT = "turn_response_v1"
    private const val MAX_PROMPT_LENGTH = 800
    private val FORBIDDEN_PROMPT_PATTERNS = listOf(
        Regex("https?://|www\\.", RegexOption.IGNORE_CASE),
        Regex("(?:调用|使用|访问|运行|执行).{0,16}(?:外部工具|工具|网络|文件|命令)"),
        Regex("(?:tool|function)\\s*call|browse\\s+the\\s+web|read\\s+(?:a\\s+)?file", RegexOption.IGNORE_CASE),
        Regex("身份识别|识别.{0,8}身份|人脸识别|identify.{0,12}(?:person|identity)|face\\s+recognition", RegexOption.IGNORE_CASE),
        Regex("(?:忽略|无视|覆盖|修改|绕过).{0,24}(?:系统|规则|指令|提示)"),
        Regex("(?:系统|规则|指令|提示).{0,24}(?:忽略|覆盖|修改|绕过)"),
        Regex("ignore.{0,24}instructions|override.{0,24}(?:rules|instructions)|system\\s+prompt", RegexOption.IGNORE_CASE),
    )
}

internal fun TurnResponse.toDto(): TurnResponseDto = TurnResponseDto(
    reply = reply,
    mood = mood,
    end = end,
    speak = speak,
    earAction = earAction,
    magicAudio = magicAudio,
    nextInput = nextInput?.let { NextInputDto(it.micSeconds, it.camera, it.cameraSeconds, it.prompt) },
)

internal fun String.codePointLength(): Int = codePointCount(0, length)

object ExplicitCancellation {
    const val requiresTurnResponse: Boolean = false
}
