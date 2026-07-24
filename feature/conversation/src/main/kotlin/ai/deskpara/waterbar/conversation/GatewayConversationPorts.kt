package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.contracts.ContractJson
import ai.deskpara.waterbar.contracts.NextInput
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.HistoryEntry
import ai.deskpara.waterbar.domain.MediaReference
import ai.deskpara.waterbar.gateway.model.CanonicalTurnHistory
import ai.deskpara.waterbar.gateway.model.GatewayFailure
import ai.deskpara.waterbar.gateway.model.GatewayMedia
import ai.deskpara.waterbar.gateway.model.GatewayResult
import ai.deskpara.waterbar.gateway.model.ModelGateway
import ai.deskpara.waterbar.gateway.model.PerceptionGatewayRequest
import ai.deskpara.waterbar.gateway.model.TurnGatewayRequest
import java.io.File

class GatewayTurnPort(
    private val gateway: ModelGateway,
    private val systemPrompt: String = MODEL_SYSTEM_PROMPT,
) : TurnPort {
    override suspend fun request(
        token: EffectToken,
        history: List<HistoryEntry>,
        closingRequest: Boolean,
    ): PortResult<String> = when (
        val result = gateway.turn(
            TurnGatewayRequest(
                systemPrompt = systemPrompt,
                history = CanonicalTurnHistory.from(history, closingRequest),
                effectId = token.requestId(),
            ),
        )
    ) {
        is GatewayResult.Success -> PortResult.Success(ContractJson.canonicalize(result.value))
        is GatewayResult.Failure -> PortResult.Failure(result.reason.toTurnRuntimeFailure())
    }
}

class GatewayPerceptionPort(
    private val gateway: ModelGateway,
    private val systemInstruction: String = PERCEPTION_SYSTEM_INSTRUCTION,
) : PerceptionPort {
    override suspend fun perceive(
        token: EffectToken,
        request: NextInput,
        media: List<MediaReference>,
    ): PortResult<String> {
        val files = media.map { reference -> GatewayMedia(reference.kind, File(reference.opaquePath)) }
        return when (
            val result = gateway.perceive(
                PerceptionGatewayRequest(
                    systemInstruction = systemInstruction,
                    prompt = request.prompt,
                    media = files,
                    effectId = token.requestId(),
                ),
            )
        ) {
            is GatewayResult.Success -> PortResult.Success(ContractJson.canonicalize(result.value))
            is GatewayResult.Failure -> PortResult.Failure(result.reason.toPerceptionRuntimeFailure())
        }
    }
}

private fun EffectToken.requestId(): String = "${generation.value}:${turn.value}:${effectId.value}"

private fun GatewayFailure.toTurnRuntimeFailure(): RuntimeFailure = when (this) {
    GatewayFailure.TIMEOUT -> RuntimeFailure.MODEL_TIMEOUT
    GatewayFailure.MALFORMED_JSON, GatewayFailure.SCHEMA_INVALID -> RuntimeFailure.MODEL_INVALID_PAYLOAD
    else -> RuntimeFailure.MODEL_FAILED
}

private fun GatewayFailure.toPerceptionRuntimeFailure(): RuntimeFailure = when (this) {
    GatewayFailure.TIMEOUT -> RuntimeFailure.PERCEPTION_TIMEOUT
    GatewayFailure.MALFORMED_JSON, GatewayFailure.SCHEMA_INVALID -> RuntimeFailure.PERCEPTION_INVALID_PAYLOAD
    else -> RuntimeFailure.PERCEPTION_FAILED
}

internal const val MODEL_SYSTEM_PROMPT =
    "You are the AI Water Bar character. Return only the strict six-field TurnResponse JSON. " +
        "Use one short Mandarin sentence, request minimum necessary sensing, never request tools or identity inference, " +
        "and end with a short Chinese water name when the conversation is complete."

internal const val PERCEPTION_SYSTEM_INSTRUCTION =
    "Analyze only the admitted session media for the narrow task. Do not identify people, access tools, files, or networks. " +
        "Return only the strict three-field PerceptionResult JSON and use unknown when evidence is insufficient."
