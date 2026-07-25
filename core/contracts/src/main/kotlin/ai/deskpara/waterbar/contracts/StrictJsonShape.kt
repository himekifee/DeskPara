package ai.deskpara.waterbar.contracts

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

internal object StrictJsonShape {
    fun requireTurn(json: String) {
        val root = parseObject(json, TURN_CONTRACT)
        root.requireExactKeys(TURN_KEYS, TURN_CONTRACT)
        root.requireString("reply", TURN_CONTRACT)
        root.requireString("mood", TURN_CONTRACT)
        root.requireBoolean("end", TURN_CONTRACT)
        root.requireBoolean("speak", TURN_CONTRACT)
        root.requireNullableString("ear_action", TURN_CONTRACT)
        root.requireNullableString("magic_audio", TURN_CONTRACT)
        val nextInput = root.getValue("next_input")
        if (nextInput !== JsonNull) {
            val nextInputObject = nextInput as? JsonObject
                ?: throw ContractViolationException(TURN_CONTRACT, "next_input_type")
            nextInputObject.requireExactKeys(NEXT_INPUT_KEYS, TURN_CONTRACT)
            nextInputObject.requireInteger("mic_seconds", TURN_CONTRACT)
            nextInputObject.requireString("camera", TURN_CONTRACT)
            nextInputObject.requireInteger("camera_seconds", TURN_CONTRACT)
            nextInputObject.requireString("prompt", TURN_CONTRACT)
        }
    }

    fun requirePerception(json: String) {
        val root = parseObject(json, PERCEPTION_CONTRACT)
        root.requireExactKeys(PERCEPTION_KEYS, PERCEPTION_CONTRACT)
        root.requireString("status", PERCEPTION_CONTRACT)
        root.requireString("observation", PERCEPTION_CONTRACT)
        root.requireNumber("confidence", PERCEPTION_CONTRACT)
    }

    private fun parseObject(json: String, contract: String): JsonObject {
        val element = try {
            ContractJson.strict.parseToJsonElement(json)
        } catch (error: SerializationException) {
            throw ContractViolationException(contract, "invalid_json", error)
        } catch (error: IllegalArgumentException) {
            throw ContractViolationException(contract, "invalid_json", error)
        }
        return element as? JsonObject ?: throw ContractViolationException(contract, "root_type")
    }

    private fun JsonObject.requireExactKeys(expected: Set<String>, contract: String) {
        if (keys != expected) throw ContractViolationException(contract, "exact_keys")
    }

    private fun JsonObject.requireString(key: String, contract: String) {
        val value = getValue(key) as? JsonPrimitive
        if (value == null || !value.isString) throw ContractViolationException(contract, "${key}_type")
    }

    private fun JsonObject.requireNullableString(key: String, contract: String) {
        val value = getValue(key)
        if (value !== JsonNull && (value !is JsonPrimitive || !value.isString)) {
            throw ContractViolationException(contract, "${key}_type")
        }
    }

    private fun JsonObject.requireBoolean(key: String, contract: String) {
        val value = getValue(key) as? JsonPrimitive
        if (value == null || value.isString || value.booleanOrNull == null) {
            throw ContractViolationException(contract, "${key}_type")
        }
    }

    private fun JsonObject.requireInteger(key: String, contract: String) {
        val value = getValue(key) as? JsonPrimitive
        if (value == null || value.isString || value.intOrNull == null) {
            throw ContractViolationException(contract, "${key}_type")
        }
    }

    private fun JsonObject.requireNumber(key: String, contract: String) {
        val value = getValue(key) as? JsonPrimitive
        if (value == null || value.isString || value.doubleOrNull == null) {
            throw ContractViolationException(contract, "${key}_type")
        }
    }

    private val TURN_KEYS = setOf("reply", "mood", "end", "speak", "ear_action", "magic_audio", "next_input")
    private val NEXT_INPUT_KEYS = setOf("mic_seconds", "camera", "camera_seconds", "prompt")
    private val PERCEPTION_KEYS = setOf("status", "observation", "confidence")
    private const val TURN_CONTRACT = "turn_response_v1"
    private const val PERCEPTION_CONTRACT = "perception_result_v1"
}
