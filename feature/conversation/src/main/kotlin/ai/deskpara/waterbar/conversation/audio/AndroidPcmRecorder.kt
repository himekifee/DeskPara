package ai.deskpara.waterbar.conversation.audio

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.annotation.RequiresPermission

class AndroidPcmRecorder private constructor(
    private val recorder: AudioRecord,
    private val echoCanceler: AcousticEchoCanceler?,
    private val noiseSuppressor: NoiseSuppressor?,
) : PcmRecorder {
    private var closed = false

    override val routed: Boolean
        get() = recorder.routedDevice != null

    override fun start() {
        check(recorder.state == AudioRecord.STATE_INITIALIZED)
        recorder.startRecording()
    }

    override fun read(buffer: ShortArray, offset: Int, length: Int): Int =
        recorder.read(buffer, offset, length, AudioRecord.READ_BLOCKING)

    override fun stop() {
        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { stop() }
        echoCanceler?.release()
        noiseSuppressor?.release()
        recorder.release()
    }

    companion object {
        @RequiresPermission(Manifest.permission.RECORD_AUDIO)
        fun create(): AndroidPcmRecorder {
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(AUDIO_SAMPLE_RATE_HZ)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val minimum = AudioRecord.getMinBufferSize(
                AUDIO_SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            check(minimum > 0)
            val recorder = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minimum, AUDIO_SAMPLE_RATE_HZ * 2))
                .build()
            check(recorder.state == AudioRecord.STATE_INITIALIZED)
            val echo = if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(recorder.audioSessionId) else null
            val noise = if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(recorder.audioSessionId) else null
            echo?.enabled = true
            noise?.enabled = true
            return AndroidPcmRecorder(recorder, echo, noise)
        }
    }
}
