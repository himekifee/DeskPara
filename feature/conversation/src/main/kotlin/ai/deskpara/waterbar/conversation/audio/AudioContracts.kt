package ai.deskpara.waterbar.conversation.audio

import java.io.Closeable
import java.io.File

const val AUDIO_SAMPLE_RATE_HZ: Int = 16_000
const val AUDIO_CHANNEL_COUNT: Int = 1
const val AUDIO_BITS_PER_SAMPLE: Int = 16
const val MAX_CAPTURE_SECONDS: Int = 15
const val MAX_WAV_BYTES: Int = 512 * 1024

enum class AudioOwner { NONE, HOTWORD, CAPTURE }

interface PcmRecorder : Closeable {
    val routed: Boolean

    fun start()

    fun read(buffer: ShortArray, offset: Int, length: Int): Int

    fun stop()
}

fun interface PcmRecorderFactory {
    fun open(): PcmRecorder
}

interface KeywordDetector : Closeable {
    fun accept(samples: ShortArray, count: Int): Boolean

    fun reset()
}

sealed interface AudioCaptureResult {
    data class Success(val file: File, val sampleCount: Int) : AudioCaptureResult
    data object NoInput : AudioCaptureResult
    data class Failure(val reason: AudioCaptureFailure) : AudioCaptureResult
}

enum class AudioCaptureFailure { BUSY, CANCELLED, RECORDER, ROUTE, OUTPUT }
