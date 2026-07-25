package ai.deskpara.waterbar.conversation.capture

import ai.deskpara.waterbar.domain.MediaKind
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MediaPolicyTest {
    @Test
    fun acceptsEachBoundedModeAndCombinedMedia() {
        assertTrue(MediaPolicy.evaluate(listOf(audio())).accepted)
        assertTrue(MediaPolicy.evaluate(listOf(image())).accepted)
        assertTrue(MediaPolicy.evaluate(listOf(video())).accepted)
        assertTrue(MediaPolicy.evaluate(listOf(audio(), image())).accepted)
        assertTrue(MediaPolicy.evaluate(listOf(audio(), video(bytes = 3_500L * 1024))).accepted)
        assertTrue(MediaPolicy.evaluate(listOf(video()), serializedBodyBytes = 6L * 1024 * 1024).accepted)
        assertTrue(MediaPolicy.evaluate(listOf(video(durationUs = MAX_VIDEO_DURATION_US))).accepted)
    }

    @Test
    fun rejectsTrackDurationGeometryRateBitrateAndSizeViolations() {
        listOf(
            video(audioTracks = 1),
            video(videoTracks = 2),
            video(durationUs = 899_999),
            video(durationUs = 10_100_001),
            video(width = 1281),
            video(width = 1000, height = 721),
            video(frameRate = 24.01),
            video(frameRate = Double.NaN),
            video(bitRate = 2_000_001),
            video(bitRate = 0),
            video(rotation = 90),
            video(bytes = MAX_VIDEO_BYTES + 1),
        ).forEach { assertFalse(MediaPolicy.evaluate(listOf(it)).accepted, it.toString()) }

        assertFalse(MediaPolicy.evaluate(listOf(audio(), video(bytes = MAX_COMBINED_VIDEO_BYTES + 1))).accepted)
        assertFalse(MediaPolicy.evaluate(listOf(video()), serializedBodyBytes = MAX_SERIALIZED_BODY_BYTES + 1).accepted)
    }

    @Test
    fun rejectsDuplicateOrMalformedMedia() {
        assertFalse(MediaPolicy.evaluate(emptyList()).accepted)
        assertFalse(MediaPolicy.evaluate(listOf(audio(), audio())).accepted)
        assertFalse(MediaPolicy.evaluate(listOf(audio(bytes = 0))).accepted)
        assertFalse(MediaPolicy.evaluate(listOf(image(width = 0))).accepted)
        assertFalse(MediaPolicy.evaluate(listOf(image(bytes = MAX_JPEG_BYTES + 1))).accepted)
    }

    private fun audio(bytes: Long = 32_044) = MediaInspection(MediaKind.AUDIO, bytes, "audio/wav")

    private fun image(bytes: Long = 100_000, width: Int = 1280) = MediaInspection(
        MediaKind.IMAGE,
        bytes,
        "image/jpeg",
        width = width,
        height = 720,
    )

    private fun video(
        bytes: Long = 1_000_000,
        width: Int = 1280,
        height: Int = 720,
        durationUs: Long = 2_000_000,
        frameRate: Double = 24.0,
        bitRate: Int = 2_000_000,
        rotation: Int = 0,
        videoTracks: Int = 1,
        audioTracks: Int = 0,
    ) = MediaInspection(
        MediaKind.VIDEO,
        bytes,
        "video/avc",
        width,
        height,
        durationUs,
        frameRate,
        bitRate,
        rotation,
        videoTracks,
        audioTracks,
    )
}
