package ai.deskpara.waterbar.conversation.capture

import ai.deskpara.waterbar.contracts.NextInput
import ai.deskpara.waterbar.contracts.TurnResponseFactory
import ai.deskpara.waterbar.conversation.PortResult
import ai.deskpara.waterbar.conversation.RuntimeFailure
import ai.deskpara.waterbar.conversation.audio.AudioCaptureResult
import ai.deskpara.waterbar.domain.MediaKind
import ai.deskpara.waterbar.domain.DomainModule
import java.io.File
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PrivacyCaptureCoordinatorTest {
    @TempDir lateinit var directory: Path
    private val sequence = AtomicInteger()

    @Test
    fun capturesAudioImageVideoAndCombinedModes() = runTest {
        val registry = EphemeralMediaRegistry()
        val coordinator = coordinator(registry = registry)

        val audio = coordinator.capture(request(2, "off", 0)) as PortResult.Success
        assertEquals(listOf(MediaKind.AUDIO), audio.value.media.map { it.kind })
        coordinator.close()
        assertEquals(0, registry.retainedCount())

        val image = coordinator.capture(request(0, "image", 0)) as PortResult.Success
        assertEquals(listOf(MediaKind.IMAGE), image.value.media.map { it.kind })
        coordinator.close()

        val video = coordinator.capture(request(0, "video", 2)) as PortResult.Success
        assertEquals(listOf(MediaKind.VIDEO), video.value.media.map { it.kind })
        coordinator.close()

        val combined = coordinator.capture(request(2, "video", 2)) as PortResult.Success
        assertEquals(listOf(MediaKind.AUDIO, MediaKind.VIDEO), combined.value.media.map { it.kind })
        assertEquals(2, registry.retainedCount())
        coordinator.close()
        assertTrue(directory.toFile().listFiles().orEmpty().none(File::isFile))
    }

    @Test
    fun partialFailureDeletesBothBranchesAndDoesNotRetry() = runTest {
        val calls = AtomicInteger()
        val camera = fakeCamera { output ->
            calls.incrementAndGet()
            output.writeBytes(byteArrayOf(1))
            CameraCaptureResult.Failed
        }
        val coordinator = coordinator(camera = camera)
        val result = coordinator.capture(request(2, "image", 0))

        assertEquals(PortResult.Failure(RuntimeFailure.CAPTURE_FAILED), result)
        assertEquals(1, calls.get())
        assertTrue(directory.toFile().listFiles().orEmpty().none(File::isFile))
    }

    @Test
    fun permissionDenialAndCameraRequestBeyondSessionLimitFailClosed() = runTest {
        val denied = coordinator(camera = fakeCamera { CameraCaptureResult.PermissionDenied })
            .capture(request(0, "image", 0))
        assertEquals(PortResult.Failure(RuntimeFailure.CAPTURE_DENIED), denied)

        val coordinator = coordinator()
        repeat(DomainModule.MAX_CAMERA_CAPTURES) {
            assertTrue(coordinator.capture(request(0, "image", 0)) is PortResult.Success)
        }
        assertEquals(
            PortResult.Failure(RuntimeFailure.CAPTURE_FAILED),
            coordinator.capture(request(0, "image", 0)),
        )
        coordinator.close()
    }

    @Test
    fun cancellationDeletesPartiallyWrittenOutputsAndCloseReleasesCamera() = runTest {
        var closed = false
        val camera = object : CameraCaptureEngine {
            override suspend fun image(output: File): CameraCaptureResult {
                output.writeBytes(byteArrayOf(1, 2, 3))
                awaitCancellation()
            }

            override suspend fun video(seconds: Int, source: File, output: File) = CameraCaptureResult.Failed
            override suspend fun close() { closed = true }
        }
        val coordinator = coordinator(camera = camera)
        val capture = launch { coordinator.capture(request(0, "image", 0)) }
        testScheduler.runCurrent()
        assertFalse(directory.toFile().listFiles().orEmpty().none(File::isFile))
        capture.cancel()
        capture.join()
        assertTrue(directory.toFile().listFiles().orEmpty().none(File::isFile))
        coordinator.close()
        assertTrue(closed)
    }

    private fun coordinator(
        registry: EphemeralMediaRegistry = EphemeralMediaRegistry(),
        camera: CameraCaptureEngine = fakeCamera(),
    ): PrivacyCaptureCoordinator = PrivacyCaptureCoordinator(
        speech = SpeechCaptureEngine { _, output ->
            output.writeBytes(ByteArray(1_024) { 1 })
            AudioCaptureResult.Success(output, 490)
        },
        camera = camera,
        allocate = { kind, source ->
            directory.resolve("${sequence.incrementAndGet()}-${kind.name.lowercase()}${if (source) ".source" else ""}").toFile()
        },
        registry = registry,
    )

    private fun fakeCamera(imageResult: (File) -> CameraCaptureResult = { output ->
        output.writeBytes(ByteArray(1_024) { 2 })
        CameraCaptureResult.Success(
            output,
            MediaInspection(MediaKind.IMAGE, output.length(), "image/jpeg", width = 1280, height = 720),
        )
    }) = object : CameraCaptureEngine {
        override suspend fun image(output: File): CameraCaptureResult = imageResult(output)

        override suspend fun video(seconds: Int, source: File, output: File): CameraCaptureResult {
            source.writeBytes(byteArrayOf(9))
            output.writeBytes(ByteArray(4_096) { 3 })
            source.delete()
            return CameraCaptureResult.Success(
                output,
                MediaInspection(
                    MediaKind.VIDEO,
                    output.length(),
                    "video/avc",
                    1280,
                    720,
                    seconds * 1_000_000L,
                    24.0,
                    1_500_000,
                    0,
                    1,
                    0,
                ),
            )
        }

        override suspend fun close() = Unit
    }

    private fun request(mic: Int, camera: String, seconds: Int): NextInput = TurnResponseFactory.parse(
        """{"reply":"请配合一下。","mood":"neutral","end":false,"speak":false,"ear_action":null,"magic_audio":null,"next_input":{"mic_seconds":$mic,"camera":"$camera","camera_seconds":$seconds,"prompt":"观察测试输入。"}}""",
    ).nextInput!!
}
