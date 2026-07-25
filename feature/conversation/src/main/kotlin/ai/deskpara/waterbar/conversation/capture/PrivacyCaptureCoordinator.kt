package ai.deskpara.waterbar.conversation.capture

import ai.deskpara.waterbar.contracts.CameraInput
import ai.deskpara.waterbar.contracts.NextInput
import ai.deskpara.waterbar.conversation.CapturePort
import ai.deskpara.waterbar.conversation.PortResult
import ai.deskpara.waterbar.conversation.RuntimeFailure
import ai.deskpara.waterbar.conversation.audio.AudioCaptureResult
import ai.deskpara.waterbar.domain.CapturePayload
import ai.deskpara.waterbar.domain.DomainModule
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.MediaKind
import ai.deskpara.waterbar.domain.MediaReference
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

fun interface SpeechCaptureEngine {
    suspend fun capture(seconds: Int, output: File): AudioCaptureResult
}

sealed interface CameraCaptureResult {
    data class Success(val file: File, val inspection: MediaInspection) : CameraCaptureResult
    data object PermissionDenied : CameraCaptureResult
    data object Failed : CameraCaptureResult
}

interface CameraCaptureEngine {
    suspend fun image(output: File): CameraCaptureResult

    suspend fun video(seconds: Int, source: File, output: File): CameraCaptureResult

    suspend fun close()
}

class PrivacyCaptureCoordinator(
    private val speech: SpeechCaptureEngine?,
    private val camera: CameraCaptureEngine?,
    private val allocate: (MediaKind, Boolean) -> File,
    private val registry: EphemeralMediaRegistry,
) : CapturePort {
    private val cameraCaptures = AtomicInteger()

    override suspend fun capture(token: EffectToken, request: NextInput): PortResult<CapturePayload> = capture(request)

    suspend fun capture(request: NextInput): PortResult<CapturePayload> = coroutineScope {
        if (request.requestsCamera() && cameraCaptures.incrementAndGet() > DomainModule.MAX_CAMERA_CAPTURES) {
            return@coroutineScope PortResult.Failure(RuntimeFailure.CAPTURE_FAILED)
        }
        val allocated = Collections.synchronizedList(mutableListOf<File>())
        val retained = Collections.synchronizedSet(mutableSetOf<File>())
        fun output(kind: MediaKind, source: Boolean): File = allocate(kind, source).also(allocated::add)
        try {
            val audio = if (request.micSeconds > 0 && speech != null) {
                async { captureSpeech(request.micSeconds, output(MediaKind.AUDIO, false)) }
            } else {
                null
            }
            val visual = when (request.camera) {
                CameraInput.OFF -> null
                CameraInput.IMAGE -> camera?.let { engine ->
                    async { captureImage(engine, output(MediaKind.IMAGE, false)) }
                }
                CameraInput.VIDEO -> camera?.let { engine ->
                    async {
                        captureVideo(
                            engine,
                            request.cameraSeconds,
                            output(MediaKind.VIDEO, true),
                            output(MediaKind.VIDEO, false),
                        )
                    }
                }
            }
            val references = mutableListOf<MediaReference>()
            val created = mutableListOf<File>()
            val audioResult = audio?.await()
            if (audioResult is AudioCaptureResult.Success) {
                created += audioResult.file
                references += MediaReference(MediaKind.AUDIO, audioResult.file.absolutePath)
            }
            val visualResult = visual?.await()
            if (visualResult is CameraCaptureResult.Success) {
                created += visualResult.file
                references += MediaReference(visualResult.inspection.kind, visualResult.file.absolutePath)
            }

            val audioAccepted = request.micSeconds == 0 || audioResult is AudioCaptureResult.Success
            val expectedVisualKind = when (request.camera) {
                CameraInput.OFF -> null
                CameraInput.IMAGE -> MediaKind.IMAGE
                CameraInput.VIDEO -> MediaKind.VIDEO
            }
            val visualAccepted = expectedVisualKind == null ||
                (visualResult is CameraCaptureResult.Success && visualResult.inspection.kind == expectedVisualKind)
            if (!audioAccepted || !visualAccepted || references.isEmpty()) {
                val reason = when {
                    visualResult is CameraCaptureResult.PermissionDenied -> RuntimeFailure.CAPTURE_DENIED
                    audioResult is AudioCaptureResult.NoInput -> RuntimeFailure.CAPTURE_NO_INPUT
                    else -> RuntimeFailure.CAPTURE_FAILED
                }
                return@coroutineScope PortResult.Failure(reason)
            }
            val inspections = buildList {
                if (audioResult is AudioCaptureResult.Success) {
                    add(MediaInspection(MediaKind.AUDIO, audioResult.file.length(), "audio/wav"))
                }
                if (visualResult is CameraCaptureResult.Success) add(visualResult.inspection)
            }
            if (!MediaPolicy.evaluate(inspections).accepted) {
                return@coroutineScope PortResult.Failure(RuntimeFailure.CAPTURE_FAILED)
            }
            created.forEach(registry::register)
            retained += created
            PortResult.Success(CapturePayload(references))
        } finally {
            allocated.filterNot(retained::contains).forEach(File::delete)
        }
    }

    suspend fun close() {
        try {
            camera?.close()
        } finally {
            registry.cleanup()
            cameraCaptures.set(0)
        }
    }

    private suspend fun captureSpeech(seconds: Int, output: File): AudioCaptureResult = try {
        checkNotNull(speech).capture(seconds, output)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        AudioCaptureResult.Failure(ai.deskpara.waterbar.conversation.audio.AudioCaptureFailure.RECORDER)
    }

    private suspend fun captureImage(engine: CameraCaptureEngine, output: File): CameraCaptureResult = try {
        engine.image(output)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        CameraCaptureResult.Failed
    }

    private suspend fun captureVideo(
        engine: CameraCaptureEngine,
        seconds: Int,
        source: File,
        output: File,
    ): CameraCaptureResult = try {
        engine.video(seconds, source, output)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        CameraCaptureResult.Failed
    }
}

private fun NextInput.requestsCamera(): Boolean = camera != CameraInput.OFF
