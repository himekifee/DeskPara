package ai.deskpara.waterbar

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.test.platform.app.InstrumentationRegistry
import ai.deskpara.waterbar.conversation.capture.JpegNormalizer
import ai.deskpara.waterbar.conversation.capture.MediaPolicy
import ai.deskpara.waterbar.conversation.capture.SilentAvcNormalizer
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Test

class CapturePipelineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun normalizesRotatedMirroredJpegWithinUploadBounds() {
        val bitmap = Bitmap.createBitmap(1600, 900, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(25, 180, 90))
            setPixel(0, 0, Color.RED)
        }
        val source = ByteArrayOutputStream().use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream))
            stream.toByteArray()
        }
        bitmap.recycle()
        val output = File(context.cacheDir, "synthetic-normalized.jpg")
        try {
            val inspection = checkNotNull(JpegNormalizer.normalize(source, 90, mirrored = true, output))
            check(MediaPolicy.evaluate(listOf(inspection)).accepted)
            check(maxOf(inspection.width!!, inspection.height!!) <= 1280)
            check(output.length() <= 1_500L * 1024)
        } finally {
            output.delete()
        }
    }

    @Test
    fun normalizesOneTwoAndTenSecondSilentAvcTracks() {
        listOf(1, 2, 10).forEach { seconds ->
            val source = File(context.cacheDir, "synthetic-$seconds-source.mp4")
            val output = File(context.cacheDir, "synthetic-$seconds-normalized.mp4")
            try {
                createSilentAvc(source, seconds)
                val inspection = checkNotNull(SilentAvcNormalizer.normalize(source, output))
                check(MediaPolicy.evaluate(listOf(inspection)).accepted) { inspection.toString() }
                check(inspection.videoTrackCount == 1)
                check(inspection.audioTrackCount == 0)
                check(inspection.rotationDegrees == 0)
                check(inspection.frameRate!! <= 24.0)
                check(inspection.durationUs!! in 900_000L..10_100_000L)
                check(!source.exists())
            } finally {
                source.delete()
                output.delete()
            }
        }
    }

    private fun createSilentAvc(output: File, seconds: Int) {
        val width = 320
        val height = 240
        val fps = 24
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 400_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var outputTrack = -1
        val info = MediaCodec.BufferInfo()
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            val frame = ByteArray(width * height * 3 / 2).apply {
                fill(0, 0, width * height)
                fill(128.toByte(), width * height, size)
            }
            repeat(seconds * fps + 1) { index ->
                val inputIndex = encoder.dequeueInputBuffer(5_000_000)
                check(inputIndex >= 0)
                encoder.getInputBuffer(inputIndex)!!.apply { clear(); put(frame) }
                encoder.queueInputBuffer(inputIndex, 0, frame.size, index * 1_000_000L / fps, 0)
                drain(encoder, muxer, info, false) { track ->
                    outputTrack = track
                    muxerStarted = true
                }
            }
            val eosIndex = encoder.dequeueInputBuffer(5_000_000)
            check(eosIndex >= 0)
            encoder.queueInputBuffer(
                eosIndex,
                0,
                0,
                seconds * 1_000_000L,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
            )
            var eos = false
            while (!eos) {
                eos = drain(encoder, muxer, info, true) { track ->
                    outputTrack = track
                    muxerStarted = true
                }
            }
            check(outputTrack >= 0)
        } finally {
            runCatching { encoder.stop() }
            encoder.release()
            if (muxerStarted) runCatching { muxer.stop() }
            muxer.release()
        }
    }

    private fun drain(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        info: MediaCodec.BufferInfo,
        waitForOutput: Boolean,
        onStarted: (Int) -> Unit,
    ): Boolean {
        while (true) {
            when (val outputIndex = encoder.dequeueOutputBuffer(info, if (waitForOutput) 5_000_000 else 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val track = muxer.addTrack(encoder.outputFormat)
                    muxer.setOrientationHint(90)
                    muxer.start()
                    onStarted(track)
                }
                else -> if (outputIndex >= 0) {
                    val encoded = encoder.getOutputBuffer(outputIndex)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0) {
                        encoded.position(info.offset)
                        encoded.limit(info.offset + info.size)
                        muxer.writeSampleData(0, encoded, info)
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    encoder.releaseOutputBuffer(outputIndex, false)
                    if (eos) return true
                }
            }
        }
    }
}
