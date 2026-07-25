package ai.deskpara.waterbar.gateway.model

import ai.deskpara.waterbar.contracts.PerceptionResult
import ai.deskpara.waterbar.contracts.TurnResponse
import ai.deskpara.waterbar.domain.MediaKind
import ai.deskpara.waterbar.domain.HistoryEntry
import java.io.File
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

const val DEFAULT_MODEL_BASE_URL = "https://llm.whitemirrors.ai/v1"
const val DEFAULT_MODEL_ID = "qwen3.5-omni-flash"
const val MAX_GATEWAY_BODY_BYTES = 6L * 1024 * 1024

data class GatewaySchemas(val turnResponse: JsonObject, val perceptionResult: JsonObject) {
    companion object {
        fun parse(turnResponse: String, perceptionResult: String): GatewaySchemas = GatewaySchemas(
            turnResponse = Json.parseToJsonElement(turnResponse) as JsonObject,
            perceptionResult = Json.parseToJsonElement(perceptionResult) as JsonObject,
        )
    }
}

@ConsistentCopyVisibility
data class ModelGatewayConfig private constructor(
    val modelUrl: HttpUrl,
    val modelId: String,
    val credential: String,
    val operationTimeoutMs: Long,
    val validationTimeoutMs: Long,
    val idempotencyVerified: Boolean,
) {
    companion object {
        fun create(
            baseUrl: String = DEFAULT_MODEL_BASE_URL,
            modelId: String = DEFAULT_MODEL_ID,
            credential: String,
            allowLoopbackForTests: Boolean = false,
            operationTimeoutMs: Long = 60_000,
            validationTimeoutMs: Long = 65_000,
            idempotencyVerified: Boolean = false,
        ): ModelGatewayConfig {
            val parsed = baseUrl.toHttpUrlOrNull() ?: throw GatewayConfigurationException()
            val loopback = parsed.host == "localhost" || parsed.host == "127.0.0.1"
            val canonical = parsed.toString().let { if (parsed.encodedPath == "/") it.removeSuffix("/") else it }
            require((parsed.isHttps || allowLoopbackForTests && loopback && parsed.scheme == "http") &&
                parsed.username.isEmpty() && parsed.password.isEmpty() && parsed.query == null &&
                parsed.fragment == null && baseUrl == canonical && '%' !in baseUrl && !baseUrl.endsWith('/') &&
                parsed.encodedPathSegments.none { it == "." || it == ".." })
            require(modelId.isNotBlank() && modelId.length <= 200 && modelId.none(Char::isWhitespace))
            require(credential.isNotBlank() && credential.length <= 2_048 && credential.none { it.isISOControl() })
            require(operationTimeoutMs in 1..60_000 && validationTimeoutMs in operationTimeoutMs..65_000)
            val modelUrl = parsed.newBuilder().addPathSegment("chat").addPathSegment("completions").build()
            return ModelGatewayConfig(
                modelUrl,
                modelId,
                credential,
                operationTimeoutMs,
                validationTimeoutMs,
                idempotencyVerified,
            )
        }

    }
}

class GatewayConfigurationException : IllegalArgumentException("invalid gateway configuration")

enum class GatewayFailure {
    UNAUTHORIZED,
    RATE_LIMITED,
    SERVER_ERROR,
    TIMEOUT,
    CANCELLED,
    MALFORMED_JSON,
    SCHEMA_INVALID,
    WRONG_MIME,
    CROSS_ORIGIN_REDIRECT,
    REDIRECT_REJECTED,
    UNSUPPORTED_AUDIO,
    UNSUPPORTED_IMAGE,
    UNSUPPORTED_VIDEO,
    BODY_TOO_LARGE,
    RESPONSE_TOO_LARGE,
    HTTP_STATUS,
    TRANSPORT_AMBIGUOUS,
}

sealed interface GatewayResult<out T> {
    data class Success<T>(val value: T) : GatewayResult<T>
    data class Failure(val reason: GatewayFailure) : GatewayResult<Nothing>
}

data class GatewayMedia(val kind: MediaKind, val file: File)

data class TurnGatewayRequest(
    val systemPrompt: String,
    val history: CanonicalTurnHistory,
    val effectId: String,
)

class CanonicalTurnHistory private constructor(internal val json: String) {
    companion object {
        fun from(history: List<HistoryEntry>, closingRequest: Boolean): CanonicalTurnHistory {
            require(history.size <= 24)
            val root = buildJsonObject {
                put("classification", "runtime_session")
                put("closing_request", closingRequest)
                put("events", buildJsonArray {
                    history.forEach { entry ->
                        add(when (entry) {
                            is HistoryEntry.AssistantTurn -> buildJsonObject {
                                put("type", "assistant_turn")
                                put("reply", entry.reply)
                                put("mood", entry.mood.name.lowercase())
                                put("ended", entry.ended)
                                put("ear_action", entry.earAction?.name?.lowercase())
                                put("magic_audio", entry.magicAudio?.name?.lowercase())
                            }
                            is HistoryEntry.Observation -> buildJsonObject {
                                put("type", "observation")
                                put("status", entry.status)
                                put("observation", entry.observation)
                                put("confidence", entry.confidence)
                            }
                        })
                    }
                })
            }
            return CanonicalTurnHistory(Json.encodeToString(JsonObject.serializer(), root).also {
                require(it.length <= 32_000)
            })
        }

        internal fun contractFixture(json: String): CanonicalTurnHistory {
            val parsed = Json.parseToJsonElement(json).requireObject()
            require(Json.encodeToString(JsonObject.serializer(), parsed) == json)
            return CanonicalTurnHistory(json)
        }
    }
}

data class PerceptionGatewayRequest(
    val systemInstruction: String,
    val prompt: String,
    val media: List<GatewayMedia>,
    val effectId: String,
)

interface ModelGateway {
    suspend fun turn(request: TurnGatewayRequest): GatewayResult<TurnResponse>

    suspend fun perceive(request: PerceptionGatewayRequest): GatewayResult<PerceptionResult>
}

internal fun validateRequestToken(value: String) {
    require(value.isNotEmpty() && value.length <= 200 && value.all { it.code in 0x21..0x7e })
}

internal fun JsonElement.requireObject(): JsonObject = this as? JsonObject
    ?: throw IllegalArgumentException("expected object")
