package ai.deskpara.waterbar.contracts

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
enum class PerceptionStatus {
    @SerialName("ok")
    OK,

    @SerialName("unknown")
    UNKNOWN,

    @SerialName("failed")
    FAILED,
}

@Serializable
data class PerceptionResultDto(
    val status: PerceptionStatus,
    val observation: String,
    val confidence: Double,
)

@ConsistentCopyVisibility
data class PerceptionResult internal constructor(
    val status: PerceptionStatus,
    val observation: String,
    val confidence: Double,
)

object PerceptionResultFactory {
    fun parse(json: String): PerceptionResult {
        val dto = try {
            StrictJsonShape.requirePerception(json)
            ContractJson.strict.decodeFromString(PerceptionResultDto.serializer(), json)
        } catch (error: ContractViolationException) {
            throw error
        } catch (error: SerializationException) {
            throw ContractViolationException(PERCEPTION_CONTRACT, "invalid_json", error)
        } catch (error: IllegalArgumentException) {
            throw ContractViolationException(PERCEPTION_CONTRACT, "invalid_json", error)
        }
        return create(dto)
    }

    fun create(dto: PerceptionResultDto): PerceptionResult {
        requireContract(dto.observation.codePointLength() <= MAX_OBSERVATION_LENGTH, "observation_length")
        requireContract(dto.confidence.isFinite(), "confidence_finite")
        requireContract(dto.confidence in 0.0..1.0, "confidence_range")
        return PerceptionResult(dto.status, dto.observation, dto.confidence)
    }

    private fun requireContract(condition: Boolean, rule: String) {
        if (!condition) throw ContractViolationException(PERCEPTION_CONTRACT, rule)
    }

    private const val PERCEPTION_CONTRACT = "perception_result_v1"
    private const val MAX_OBSERVATION_LENGTH = 500
}

internal fun PerceptionResult.toDto(): PerceptionResultDto = PerceptionResultDto(status, observation, confidence)
