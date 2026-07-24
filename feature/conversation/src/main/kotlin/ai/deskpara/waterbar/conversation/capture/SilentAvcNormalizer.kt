package ai.deskpara.waterbar.conversation.capture

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import ai.deskpara.waterbar.domain.MediaKind
import java.io.File
import java.nio.ByteBuffer

object AvcMediaInspector {
    fun inspect(file: File): MediaInspection? = runCatching {
        require(file.isFile && file.length() > 0)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            var videoFormat: MediaFormat? = null
            var videoIndex = -1
            var videoTracks = 0
            var audioTracks = 0
            repeat(extractor.trackCount) { index ->
                val format = extractor.getTrackFormat(index)
                when {
                    format.string(MediaFormat.KEY_MIME).startsWith("video/") -> {
                        videoTracks++
                        videoFormat = format
                        videoIndex = index
                    }
                    format.string(MediaFormat.KEY_MIME).startsWith("audio/") -> audioTracks++
                }
            }
            val format = checkNotNull(videoFormat)
            require(videoIndex >= 0)
            extractor.selectTrack(videoIndex)
            var firstPts = Long.MAX_VALUE
            var lastPts = Long.MIN_VALUE
            var frameCount = 0L
            while (extractor.sampleTime >= 0) {
                if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0 || extractor.sampleSize > 0) {
                    firstPts = minOf(firstPts, extractor.sampleTime)
                    lastPts = maxOf(lastPts, extractor.sampleTime)
                    frameCount++
                }
                if (!extractor.advance()) break
            }
            val durationUs = if (frameCount > 1) lastPts - firstPts else format.long(MediaFormat.KEY_DURATION)
            val frameRate = if (durationUs > 0 && frameCount > 1) {
                (frameCount - 1).toDouble() * 1_000_000.0 / durationUs
            } else {
                format.int(MediaFormat.KEY_FRAME_RATE).toDouble()
            }
            val calculatedBitRate = if (durationUs > 0) {
                (file.length() * 8_000_000L / durationUs).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            } else {
                Int.MAX_VALUE
            }
            MediaInspection(
                kind = MediaKind.VIDEO,
                bytes = file.length(),
                mimeType = format.string(MediaFormat.KEY_MIME),
                width = format.int(MediaFormat.KEY_WIDTH),
                height = format.int(MediaFormat.KEY_HEIGHT),
                durationUs = durationUs,
                frameRate = frameRate,
                bitRate = calculatedBitRate,
                rotationDegrees = format.intOrZero(MediaFormat.KEY_ROTATION),
                videoTrackCount = videoTracks,
                audioTrackCount = audioTracks,
            )
        } finally {
            extractor.release()
        }
    }.getOrNull()
}

object SilentAvcNormalizer {
    private const val MIN_FRAME_INTERVAL_US = 1_000_000L / 24L

    fun normalize(source: File, output: File): MediaInspection? {
        output.delete()
        return try {
            remuxBoundedTrack(source, output)
            AvcMediaInspector.inspect(output)?.takeIf { MediaPolicy.evaluate(listOf(it)).accepted }
                ?: error("normalized AVC exceeds policy")
        } catch (_: Exception) {
            output.delete()
            null
        } finally {
            source.delete()
        }
    }

    private fun remuxBoundedTrack(source: File, output: File) {
        require(source.isFile && source.length() > 0)
        output.parentFile?.mkdirs()
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            extractor.setDataSource(source.absolutePath)
            var selectedTrack = -1
            var selectedFormat: MediaFormat? = null
            var audioTracks = 0
            repeat(extractor.trackCount) { index ->
                val format = extractor.getTrackFormat(index)
                when {
                    format.string(MediaFormat.KEY_MIME) == "video/avc" -> {
                        require(selectedTrack == -1) { "multiple AVC tracks" }
                        selectedTrack = index
                        selectedFormat = format
                    }
                    format.string(MediaFormat.KEY_MIME).startsWith("video/") -> error("non-AVC video")
                    format.string(MediaFormat.KEY_MIME).startsWith("audio/") -> audioTracks++
                }
            }
            require(selectedTrack >= 0 && audioTracks == 0)
            val format = checkNotNull(selectedFormat)
            require(format.int(MediaFormat.KEY_WIDTH) > 0 && format.int(MediaFormat.KEY_HEIGHT) > 0)
            require(maxOf(format.int(MediaFormat.KEY_WIDTH), format.int(MediaFormat.KEY_HEIGHT)) <= 1280)
            require(minOf(format.int(MediaFormat.KEY_WIDTH), format.int(MediaFormat.KEY_HEIGHT)) <= 720)
            format.setInteger(MediaFormat.KEY_ROTATION, 0)
            extractor.selectTrack(selectedTrack)
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer.setOrientationHint(0)
            val outputTrack = muxer.addTrack(format)
            muxer.start()
            muxerStarted = true

            val capacity = format.intOrZero(MediaFormat.KEY_MAX_INPUT_SIZE).coerceIn(1024 * 1024, 8 * 1024 * 1024)
            val buffer = ByteBuffer.allocateDirect(capacity)
            val info = MediaCodec.BufferInfo()
            var firstPts = -1L
            var lastWrittenPts = -MIN_FRAME_INTERVAL_US
            var samples = 0
            while (extractor.sampleTime >= 0) {
                val sourcePts = extractor.sampleTime
                if (firstPts < 0) firstPts = sourcePts
                val normalizedPts = (sourcePts - firstPts).coerceAtLeast(0)
                val shouldWrite = samples == 0 || normalizedPts - lastWrittenPts >= MIN_FRAME_INTERVAL_US
                if (shouldWrite) {
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    require(size > 0)
                    val sourceFlags = extractor.sampleFlags
                    require(sourceFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0)
                    val outputFlags =
                        (if (sourceFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0) or
                            (if (sourceFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0) {
                                MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                            } else {
                                0
                            })
                    info.set(0, size, normalizedPts, outputFlags)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        muxer.writeSampleData(outputTrack, buffer, info)
                        lastWrittenPts = normalizedPts
                        samples++
                    }
                }
                if (!extractor.advance()) break
            }
            require(samples > 1)
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractor.release()
        }
    }
}

private fun MediaFormat.string(key: String): String = getString(key).orEmpty()
private fun MediaFormat.int(key: String): Int = if (containsKey(key)) getInteger(key) else 0
private fun MediaFormat.intOrZero(key: String): Int = runCatching { int(key) }.getOrDefault(0)
private fun MediaFormat.long(key: String): Long = if (containsKey(key)) getLong(key) else 0L
