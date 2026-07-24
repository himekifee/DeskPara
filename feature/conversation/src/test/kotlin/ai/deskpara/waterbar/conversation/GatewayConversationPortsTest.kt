package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.contracts.CameraInput
import ai.deskpara.waterbar.contracts.NextInputDto
import ai.deskpara.waterbar.contracts.PerceptionResultDto
import ai.deskpara.waterbar.contracts.PerceptionResultFactory
import ai.deskpara.waterbar.contracts.PerceptionStatus
import ai.deskpara.waterbar.contracts.TurnResponseDto
import ai.deskpara.waterbar.contracts.TurnResponseFactory
import ai.deskpara.waterbar.contracts.Mood
import ai.deskpara.waterbar.domain.EffectId
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.MediaKind
import ai.deskpara.waterbar.domain.MediaReference
import ai.deskpara.waterbar.domain.SessionGeneration
import ai.deskpara.waterbar.domain.TurnOrdinal
import ai.deskpara.waterbar.gateway.model.GatewayFailure
import ai.deskpara.waterbar.gateway.model.GatewayResult
import ai.deskpara.waterbar.gateway.model.ModelGateway
import ai.deskpara.waterbar.gateway.model.PerceptionGatewayRequest
import ai.deskpara.waterbar.gateway.model.TurnGatewayRequest
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class GatewayConversationPortsTest {
    @field:TempDir
    lateinit var temporaryDirectory: File

    @Test
    fun `effect identity reaches both gateway requests and typed values remain strict`() = kotlinx.coroutines.test.runTest {
        val gateway = RecordingGateway()
        val turn = GatewayTurnPort(gateway).request(token, emptyList(), closingRequest = false)
        val media = temporaryDirectory.resolve("capture.wav").apply { writeBytes(validWav()) }
        val perception = GatewayPerceptionPort(gateway).perceive(
            token,
            TurnResponseFactory.create(turnDto).nextInput!!,
            listOf(MediaReference(MediaKind.AUDIO, media.absolutePath)),
        )

        assertTrue(turn is PortResult.Success)
        assertTrue(perception is PortResult.Success)
        assertEquals("7:2:9", gateway.turnRequest?.effectId)
        assertEquals("7:2:9", gateway.perceptionRequest?.effectId)
        TurnResponseFactory.parse((turn as PortResult.Success).value)
        PerceptionResultFactory.parse((perception as PortResult.Success).value)
    }

    @Test
    fun `gateway failures map to reducer failure categories`() = kotlinx.coroutines.test.runTest {
        val gateway = RecordingGateway(
            turnResult = GatewayResult.Failure(GatewayFailure.TIMEOUT),
            perceptionResult = GatewayResult.Failure(GatewayFailure.SCHEMA_INVALID),
        )
        assertEquals(
            PortResult.Failure(RuntimeFailure.MODEL_TIMEOUT),
            GatewayTurnPort(gateway).request(token, emptyList(), false),
        )
        assertEquals(
            PortResult.Failure(RuntimeFailure.PERCEPTION_INVALID_PAYLOAD),
            GatewayPerceptionPort(gateway).perceive(
                token,
                TurnResponseFactory.create(turnDto).nextInput!!,
                listOf(MediaReference(MediaKind.AUDIO, temporaryDirectory.resolve("missing.wav").absolutePath)),
            ),
        )
    }

    private class RecordingGateway(
        private val turnResult: GatewayResult<ai.deskpara.waterbar.contracts.TurnResponse> =
            GatewayResult.Success(TurnResponseFactory.create(turnDto)),
        private val perceptionResult: GatewayResult<ai.deskpara.waterbar.contracts.PerceptionResult> =
            GatewayResult.Success(PerceptionResultFactory.create(PerceptionResultDto(PerceptionStatus.OK, "clear", 0.9))),
    ) : ModelGateway {
        var turnRequest: TurnGatewayRequest? = null
        var perceptionRequest: PerceptionGatewayRequest? = null

        override suspend fun turn(request: TurnGatewayRequest) = turnResult.also { turnRequest = request }
        override suspend fun perceive(request: PerceptionGatewayRequest) = perceptionResult.also { perceptionRequest = request }
    }

    private companion object {
        val token = EffectToken(SessionGeneration(7), TurnOrdinal(2), EffectId(9))
        val turnDto = TurnResponseDto(
            reply = "说吧。",
            mood = Mood.NEUTRAL,
            end = false,
            drinkName = null,
            speak = true,
            nextInput = NextInputDto(2, CameraInput.OFF, 0, "转写用户原话。"),
        )

        fun validWav(): ByteArray = ByteArray(44).also {
            "RIFF".encodeToByteArray().copyInto(it, 0)
            "WAVE".encodeToByteArray().copyInto(it, 8)
        }
    }
}
