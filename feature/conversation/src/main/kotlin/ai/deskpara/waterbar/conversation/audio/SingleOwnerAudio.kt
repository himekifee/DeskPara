package ai.deskpara.waterbar.conversation.audio

import java.io.Closeable
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SingleOwnerAudio(
    private val scope: CoroutineScope,
    private val recorderFactory: PcmRecorderFactory,
    private val keywordDetector: KeywordDetector?,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val minimumSignalPeak: Int = 32,
    private val nowMs: () -> Long = android.os.SystemClock::elapsedRealtime,
) : Closeable {
    private val transition = Mutex()
    private val mutableDetections = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    private var hotwordJob: Job? = null
    private var activeJob: Job? = null
    private var activeRecorder: PcmRecorder? = null
    private var hotwordArmed = false
    private var playbackSuppressed = false
    private var closed = false

    @Volatile
    var owner: AudioOwner = AudioOwner.NONE
        private set

    val detections: Flow<Long> = mutableDetections.asSharedFlow()

    suspend fun armHotword() {
        transition.withLock {
            check(!closed)
            hotwordArmed = true
            startHotwordLocked()
        }
    }

    suspend fun disarmHotword() {
        transition.withLock {
            hotwordArmed = false
            stopHotwordLocked()
        }
    }

    suspend fun stopAll() {
        transition.withLock {
            hotwordArmed = false
            playbackSuppressed = true
            stopActiveLocked()
        }
    }

    suspend fun playbackStarted() {
        transition.withLock {
            playbackSuppressed = true
            stopActiveLocked()
        }
    }

    suspend fun playbackEnded() {
        transition.withLock {
            if (closed) return
            playbackSuppressed = false
            startHotwordLocked()
        }
    }

    suspend fun capture(seconds: Int, output: File): AudioCaptureResult {
        require(seconds in 1..MAX_CAPTURE_SECONDS)
        val recorder = transition.withLock {
            if (closed || playbackSuppressed || owner == AudioOwner.CAPTURE) {
                return AudioCaptureResult.Failure(AudioCaptureFailure.BUSY)
            }
            stopHotwordLocked()
            recorderFactory.open().also {
                activeRecorder = it
                activeJob = currentCoroutineContext()[Job]
                owner = AudioOwner.CAPTURE
            }
        }
        var peak = 0
        var readFailed = false
        var captureCancelled = false
        return try {
            recorder.start()
            if (!recorder.routed) return AudioCaptureResult.Failure(AudioCaptureFailure.ROUTE)
            val maxSamples = minOf(seconds * AUDIO_SAMPLE_RATE_HZ, (MAX_WAV_BYTES - Pcm16Wav.HEADER_BYTES) / 2)
            val captureJob = currentCoroutineContext()[Job]
            val count = Pcm16Wav.write(output, maxSamples) { buffer ->
                if (captureJob?.isActive == false) {
                    captureCancelled = true
                    return@write -1
                }
                val read = recorder.read(buffer, 0, buffer.size)
                if (read < 0) readFailed = true
                repeat(read.coerceAtLeast(0)) { index -> peak = maxOf(peak, abs(buffer[index].toInt())) }
                read
            }
            when {
                captureCancelled -> AudioCaptureResult.Failure(AudioCaptureFailure.CANCELLED)
                readFailed -> AudioCaptureResult.Failure(AudioCaptureFailure.RECORDER)
                count == 0 || peak < minimumSignalPeak -> AudioCaptureResult.NoInput
                !Pcm16Wav.isValid(output) -> AudioCaptureResult.Failure(AudioCaptureFailure.OUTPUT)
                else -> AudioCaptureResult.Success(output, count)
            }
        } catch (_: CancellationException) {
            AudioCaptureResult.Failure(AudioCaptureFailure.CANCELLED)
        } catch (_: RuntimeException) {
            AudioCaptureResult.Failure(AudioCaptureFailure.RECORDER)
        } finally {
            runCatching { recorder.stop() }
            recorder.close()
            transition.withLock {
                if (activeRecorder === recorder) {
                    activeRecorder = null
                    activeJob = null
                    owner = AudioOwner.NONE
                }
                startHotwordLocked()
            }
            if (captureCancelled || readFailed || peak < minimumSignalPeak || !Pcm16Wav.isValid(output)) output.delete()
        }
    }

    suspend fun release() {
        transition.withLock {
            if (closed) return
            closed = true
            hotwordArmed = false
            playbackSuppressed = true
            stopActiveLocked()
            hotwordJob?.cancelAndJoin()
            hotwordJob = null
            activeRecorder?.close()
            activeRecorder = null
            activeJob = null
            owner = AudioOwner.NONE
            keywordDetector?.close()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        hotwordArmed = false
        playbackSuppressed = true
        runCatching { activeRecorder?.stop() }
        activeJob?.cancel()
        hotwordJob?.cancel()
        activeRecorder?.close()
        activeRecorder = null
        owner = AudioOwner.NONE
        keywordDetector?.close()
    }

    private fun startHotwordLocked() {
        if (closed || playbackSuppressed || !hotwordArmed || keywordDetector == null || hotwordJob?.isActive == true) return
        hotwordJob = scope.launch(dispatcher) {
            val recorder = recorderFactory.open()
            activeRecorder = recorder
            activeJob = currentCoroutineContext()[Job]
            owner = AudioOwner.HOTWORD
            try {
                recorder.start()
                val buffer = ShortArray(800)
                while (currentCoroutineContext().isActive) {
                    val count = recorder.read(buffer, 0, buffer.size)
                    if (count <= 0) break
                    if (keywordDetector.accept(buffer, count)) {
                        mutableDetections.tryEmit(nowMs())
                        keywordDetector.reset()
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                recorder.close()
                if (activeRecorder === recorder) {
                    activeRecorder = null
                    activeJob = null
                    owner = AudioOwner.NONE
                }
            }
        }
    }

    private suspend fun stopHotwordLocked() {
        if (owner == AudioOwner.HOTWORD) runCatching { activeRecorder?.stop() }
        hotwordJob?.cancelAndJoin()
        hotwordJob = null
        if (owner == AudioOwner.HOTWORD) {
            activeRecorder = null
            activeJob = null
            owner = AudioOwner.NONE
        }
    }

    private suspend fun stopActiveLocked() {
        runCatching { activeRecorder?.stop() }
        activeJob?.cancel()
        if (owner == AudioOwner.HOTWORD) stopHotwordLocked()
    }
}
