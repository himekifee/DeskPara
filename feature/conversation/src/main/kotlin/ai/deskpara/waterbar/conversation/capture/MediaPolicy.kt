package ai.deskpara.waterbar.conversation.capture

import ai.deskpara.waterbar.domain.MediaKind

const val MAX_JPEG_BYTES: Long = 1_500L * 1024
const val MAX_VIDEO_BYTES: Long = 4L * 1024 * 1024
const val MAX_COMBINED_VIDEO_BYTES: Long = 3_500L * 1024
const val MAX_COMBINED_MEDIA_BYTES: Long = 4L * 1024 * 1024
const val MAX_SERIALIZED_BODY_BYTES: Long = 6L * 1024 * 1024
const val MAX_VIDEO_BIT_RATE: Int = 2_000_000
const val MAX_VIDEO_FRAME_RATE: Double = 24.0
const val MAX_VIDEO_DURATION_US: Long = 10_100_000L

data class MediaInspection(
    val kind: MediaKind,
    val bytes: Long,
    val mimeType: String,
    val width: Int? = null,
    val height: Int? = null,
    val durationUs: Long? = null,
    val frameRate: Double? = null,
    val bitRate: Int? = null,
    val rotationDegrees: Int? = null,
    val videoTrackCount: Int = 0,
    val audioTrackCount: Int = 0,
)

data class MediaPolicyResult(val accepted: Boolean, val failures: List<String>)

object MediaPolicy {
    fun evaluate(media: List<MediaInspection>, serializedBodyBytes: Long? = null): MediaPolicyResult {
        val failures = buildList {
            if (media.isEmpty() || media.map(MediaInspection::kind).distinct().size != media.size) add("media-set")
            if (serializedBodyBytes != null && (serializedBodyBytes <= 0 || serializedBodyBytes > MAX_SERIALIZED_BODY_BYTES)) {
                add("serialized-size")
            }
            media.forEach { item ->
                if (item.bytes <= 0) add("empty-${item.kind.name}")
                when (item.kind) {
                    MediaKind.AUDIO -> {
                        if (item.mimeType != "audio/wav" || item.bytes > 512L * 1024) add("audio-bounds")
                    }
                    MediaKind.IMAGE -> {
                        val width = item.width ?: 0
                        val height = item.height ?: 0
                        if (item.mimeType != "image/jpeg" || item.bytes > MAX_JPEG_BYTES ||
                            width <= 0 || height <= 0 || maxOf(width, height) > 1280
                        ) {
                            add("image-bounds")
                        }
                    }
                    MediaKind.VIDEO -> {
                        val width = item.width ?: 0
                        val height = item.height ?: 0
                        val duration = item.durationUs ?: 0
                        val frameRate = item.frameRate ?: Double.POSITIVE_INFINITY
                        val bitRate = item.bitRate ?: Int.MAX_VALUE
                        if (item.mimeType != "video/avc" || item.videoTrackCount != 1 || item.audioTrackCount != 0) {
                            add("video-tracks")
                        }
                        if (width <= 0 || height <= 0 || maxOf(width, height) > 1280 || minOf(width, height) > 720 ||
                            duration !in 900_000L..MAX_VIDEO_DURATION_US || !frameRate.isFinite() || frameRate <= 0.0 ||
                            frameRate > MAX_VIDEO_FRAME_RATE || bitRate !in 1..MAX_VIDEO_BIT_RATE ||
                            item.rotationDegrees != 0
                        ) {
                            add("video-bounds")
                        }
                    }
                }
            }
            val video = media.singleOrNull { it.kind == MediaKind.VIDEO }
            if (video != null) {
                val combined = media.size > 1
                val videoLimit = if (combined) MAX_COMBINED_VIDEO_BYTES else MAX_VIDEO_BYTES
                if (video.bytes > videoLimit) add("video-size")
            }
            if (media.sumOf(MediaInspection::bytes) > MAX_COMBINED_MEDIA_BYTES) add("combined-size")
        }
        return MediaPolicyResult(failures.isEmpty(), failures.distinct())
    }
}
