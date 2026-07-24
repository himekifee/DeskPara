package ai.deskpara.waterbar.conversation.audio

import ai.deskpara.waterbar.contracts.CameraInput
import ai.deskpara.waterbar.contracts.NextInput
import ai.deskpara.waterbar.conversation.CapturePort
import ai.deskpara.waterbar.conversation.PortResult
import ai.deskpara.waterbar.conversation.RuntimeFailure
import ai.deskpara.waterbar.domain.CapturePayload
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.MediaKind
import ai.deskpara.waterbar.domain.MediaReference
import java.io.File

class SpeechCaptureAdapter(
    private val audio: SingleOwnerAudio,
    private val allocateOutput: () -> File,
) : CapturePort {
    override suspend fun capture(token: EffectToken, request: NextInput): PortResult<CapturePayload> = capture(request)

    suspend fun capture(request: NextInput): PortResult<CapturePayload> {
        if (request.micSeconds == 0) return PortResult.Failure(RuntimeFailure.CAPTURE_NO_INPUT)
        if (request.camera != CameraInput.OFF) return PortResult.Failure(RuntimeFailure.CAPTURE_FAILED)
        return when (val result = audio.capture(request.micSeconds, allocateOutput())) {
            is AudioCaptureResult.Success -> PortResult.Success(
                CapturePayload(listOf(MediaReference(MediaKind.AUDIO, result.file.absolutePath))),
            )
            AudioCaptureResult.NoInput -> PortResult.Failure(RuntimeFailure.CAPTURE_NO_INPUT)
            is AudioCaptureResult.Failure -> PortResult.Failure(
                when (result.reason) {
                    AudioCaptureFailure.ROUTE -> RuntimeFailure.CAPTURE_NO_INPUT
                    AudioCaptureFailure.CANCELLED -> RuntimeFailure.CAPTURE_FAILED
                    else -> RuntimeFailure.CAPTURE_FAILED
                },
            )
        }
    }
}
