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
    @SerialName("drink_name") val drinkName: String?,
    val speak: Boolean,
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
    val drinkName: String?,
    val speak: Boolean,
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
        validateReply(dto.reply)
        dto.drinkName?.let(::validateDrinkName)

        val nextInput = dto.nextInput?.let(::validateNextInput)
        if (dto.end) {
            requireContract(nextInput == null, "terminal_next_input")
            requireContract(dto.drinkName != null, "terminal_drink_name")
        } else {
            val activeNextInput = nextInput
                ?: throw ContractViolationException(TURN_CONTRACT, "nonterminal_next_input")
            requireContract(
                activeNextInput.micSeconds > 0 || activeNextInput.camera != CameraInput.OFF,
                "nonterminal_sensor",
            )
        }

        return TurnResponse(
            reply = dto.reply,
            mood = dto.mood,
            end = dto.end,
            drinkName = dto.drinkName,
            speak = dto.speak,
            nextInput = nextInput,
        )
    }

    private fun validateNextInput(dto: NextInputDto): NextInput {
        requireContract(dto.micSeconds in 0..15, "mic_seconds")
        when (dto.camera) {
            CameraInput.OFF, CameraInput.IMAGE -> requireContract(dto.cameraSeconds == 0, "camera_seconds")
            CameraInput.VIDEO -> requireContract(dto.cameraSeconds in 1..3, "camera_seconds")
        }
        requireContract(dto.prompt.codePointLength() <= MAX_PROMPT_LENGTH, "prompt_length")
        requireContract(FORBIDDEN_PROMPT_PATTERNS.none { it.containsMatchIn(dto.prompt) }, "prompt_content")
        return NextInput(dto.micSeconds, dto.camera, dto.cameraSeconds, dto.prompt)
    }

    private fun validateReply(reply: String) {
        requireContract(reply.isNotBlank(), "reply_blank")
        requireContract(reply.codePointLength() <= MAX_REPLY_LENGTH, "reply_length")
        requireContract('\n' !in reply && '\r' !in reply, "reply_line")
        val terminatorIndexes = reply.indices.filter { reply[it] in SENTENCE_TERMINATORS }
        requireContract(terminatorIndexes.size <= 1, "reply_sentence")
        requireContract(terminatorIndexes.isEmpty() || terminatorIndexes.single() == reply.lastIndex, "reply_sentence")
    }

    private fun validateDrinkName(drinkName: String) {
        requireContract(WATER_NAME.matches(drinkName), "drink_name")
    }

    private fun requireContract(condition: Boolean, rule: String) {
        if (!condition) throw ContractViolationException(TURN_CONTRACT, rule)
    }

    private const val TURN_CONTRACT = "turn_response_v1"
    private const val MAX_REPLY_LENGTH = 80
    private const val MAX_PROMPT_LENGTH = 800
    private const val SENTENCE_TERMINATORS = ".。！？!?"
    private val WATER_NAME = Regex("^[\\u3400-\\u4DBF\\u4E00-\\u9FFF]{3,9}水$")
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
    drinkName = drinkName,
    speak = speak,
    nextInput = nextInput?.let { NextInputDto(it.micSeconds, it.camera, it.cameraSeconds, it.prompt) },
)

internal fun String.codePointLength(): Int = codePointCount(0, length)

object ExplicitCancellation {
    const val requiresTurnResponse: Boolean = false
}
