package ai.deskpara.waterbar.conversation.capture

import android.content.Context
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

fun interface CameraPermissionGate {
    suspend fun ensureCameraPermission(): Boolean
}

class CameraXCaptureEngine(
    context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val permission: CameraPermissionGate,
    private val targetRotation: Int = Surface.ROTATION_0,
) : CameraCaptureEngine {
    private val appContext = context.applicationContext
    private val executor = ContextCompat.getMainExecutor(appContext)
    private val operation = Mutex()
    private val activeRecording = AtomicReference<Recording?>()
    @Volatile private var provider: ProcessCameraProvider? = null

    override suspend fun image(output: File): CameraCaptureResult = operation.withLock {
        if (!permission.ensureCameraPermission()) return@withLock CameraCaptureResult.PermissionDenied
        val source = File(output.parentFile, "${output.name}.source")
        try {
            val cameraProvider = cameraProvider()
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setTargetRotation(targetRotation)
                .build()
            withContext(Dispatchers.Main.immediate) {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_FRONT_CAMERA, capture)
            }
            val captured = takePicture(capture, source)
            if (!captured) return@withLock CameraCaptureResult.Failed
            val inspection = withContext(Dispatchers.IO) {
                JpegNormalizer.normalize(source.readBytes(), rotationDegrees = 0, mirrored = false, output = output)
            } ?: return@withLock CameraCaptureResult.Failed
            CameraCaptureResult.Success(output, inspection)
        } finally {
            source.delete()
            unbind()
        }
    }

    override suspend fun video(seconds: Int, source: File, output: File): CameraCaptureResult = operation.withLock {
        require(seconds in 1..10)
        if (!permission.ensureCameraPermission()) return@withLock CameraCaptureResult.PermissionDenied
        try {
            val cameraProvider = cameraProvider()
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.SD))
                .setTargetVideoEncodingBitRate(TARGET_VIDEO_BIT_RATE)
                .build()
            val capture = VideoCapture.Builder(recorder)
                .setTargetRotation(targetRotation)
                .build()
            withContext(Dispatchers.Main.immediate) {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_FRONT_CAMERA, capture)
            }
            val finalized = CompletableDeferred<VideoRecordEvent.Finalize>()
            val recording = recorder.prepareRecording(appContext, FileOutputOptions.Builder(source).build())
                .start(executor) { event -> if (event is VideoRecordEvent.Finalize) finalized.complete(event) }
            activeRecording.set(recording)
            try {
                delay(seconds * 1_000L)
                recording.stop()
                val event = finalized.await()
                if (event.hasError() || !source.isFile || source.length() == 0L) {
                    return@withLock CameraCaptureResult.Failed
                }
            } finally {
                activeRecording.compareAndSet(recording, null)
                recording.close()
            }
            val inspection = withContext(Dispatchers.IO) { SilentAvcNormalizer.normalize(source, output) }
                ?: return@withLock CameraCaptureResult.Failed
            CameraCaptureResult.Success(output, inspection)
        } finally {
            source.delete()
            unbind()
        }
    }

    override suspend fun close() {
        activeRecording.getAndSet(null)?.runCatching { stop() }
        unbind()
    }

    private suspend fun cameraProvider(): ProcessCameraProvider = provider ?: withContext(Dispatchers.IO) {
        ProcessCameraProvider.getInstance(appContext).get()
    }.also { provider = it }

    private suspend fun takePicture(capture: ImageCapture, output: File): Boolean =
        suspendCancellableCoroutine { continuation ->
            capture.takePicture(
                ImageCapture.OutputFileOptions.Builder(output).build(),
                executor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                },
            )
        }

    private suspend fun unbind() {
        withContext(NonCancellable + Dispatchers.Main.immediate) { provider?.unbindAll() }
    }

    private companion object {
        const val TARGET_VIDEO_BIT_RATE = 1_500_000
    }
}
