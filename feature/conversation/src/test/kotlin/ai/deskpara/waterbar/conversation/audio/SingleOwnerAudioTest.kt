package ai.deskpara.waterbar.conversation.audio

import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class SingleOwnerAudioTest {
    @TempDir
    lateinit var temporaryDirectory: File

    @Test
    fun `one recorder is active across one hundred capture cycles`() = runTest {
        val factory = TrackingRecorderFactory(samplesPerRecorder = 320, sample = 1_000)
        val audio = SingleOwnerAudio(this, factory, keywordDetector = null, dispatcher = StandardTestDispatcher(testScheduler))

        repeat(100) { index ->
            val result = audio.capture(1, temporaryDirectory.resolve("capture-$index.wav"))
            assertInstanceOf(AudioCaptureResult.Success::class.java, result)
            assertEquals(AudioOwner.NONE, audio.owner)
        }

        assertEquals(1, factory.maximumActive.get())
        assertEquals(100, factory.opened.get())
        assertEquals(100, factory.closed.get())
        audio.release()
    }

    @Test
    fun `fifteen second capture is bounded valid pcm16 mono wav`() = runTest {
        val factory = TrackingRecorderFactory(samplesPerRecorder = Int.MAX_VALUE, sample = 2_000)
        val audio = SingleOwnerAudio(this, factory, keywordDetector = null, dispatcher = StandardTestDispatcher(testScheduler))
        val output = temporaryDirectory.resolve("max.wav")

        val result = assertInstanceOf(AudioCaptureResult.Success::class.java, audio.capture(15, output))

        assertEquals(15 * AUDIO_SAMPLE_RATE_HZ, result.sampleCount)
        assertEquals(Pcm16Wav.HEADER_BYTES + result.sampleCount * 2L, output.length())
        assertTrue(output.length() <= MAX_WAV_BYTES)
        assertTrue(Pcm16Wav.isValid(output))
        audio.release()
    }

    @Test
    fun `silence and missing route produce no retained file`() = runTest {
        val silent = SingleOwnerAudio(
            this,
            TrackingRecorderFactory(samplesPerRecorder = 320, sample = 0),
            keywordDetector = null,
            dispatcher = StandardTestDispatcher(testScheduler),
        )
        val silentFile = temporaryDirectory.resolve("silent.wav")
        assertEquals(AudioCaptureResult.NoInput, silent.capture(1, silentFile))
        assertFalse(silentFile.exists())
        silent.release()

        val unrouted = SingleOwnerAudio(
            this,
            TrackingRecorderFactory(samplesPerRecorder = 320, sample = 1_000, routed = false),
            keywordDetector = null,
            dispatcher = StandardTestDispatcher(testScheduler),
        )
        val routeFile = temporaryDirectory.resolve("route.wav")
        assertEquals(AudioCaptureResult.Failure(AudioCaptureFailure.ROUTE), unrouted.capture(1, routeFile))
        assertFalse(routeFile.exists())
        unrouted.release()
    }

    @Test
    fun `recorder error rejects and deletes partial wav`() = runTest {
        val audio = SingleOwnerAudio(
            this,
            TrackingRecorderFactory(samplesPerRecorder = 320, sample = 1_000, terminalCode = -6),
            keywordDetector = null,
            dispatcher = StandardTestDispatcher(testScheduler),
        )
        val output = temporaryDirectory.resolve("dead-object.wav")

        assertEquals(AudioCaptureResult.Failure(AudioCaptureFailure.RECORDER), audio.capture(1, output))
        assertFalse(output.exists())
        audio.release()
    }

    @Test
    fun `playback suppression prevents hotword self wake and lifecycle releases`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val detector = AlwaysDetectKeyword()
        val factory = TrackingRecorderFactory(samplesPerRecorder = 80, sample = 1_000)
        val audio = SingleOwnerAudio(
            this,
            factory,
            detector,
            dispatcher,
            nowMs = { 500L },
        )
        val detection = async { withTimeout(1_000) { audio.detections.first() } }

        audio.playbackStarted()
        audio.armHotword()
        runCurrent()
        assertFalse(detection.isCompleted)
        assertEquals(0, factory.opened.get())

        audio.playbackEnded()
        runCurrent()
        assertEquals(500L, detection.await())
        audio.release()
        assertEquals(factory.opened.get(), factory.closed.get())
        assertTrue(detector.closed)
    }
}

private class TrackingRecorderFactory(
    private val samplesPerRecorder: Int,
    private val sample: Short,
    private val routed: Boolean = true,
    private val terminalCode: Int = 0,
) : PcmRecorderFactory {
    val opened = AtomicInteger()
    val closed = AtomicInteger()
    val maximumActive = AtomicInteger()
    private val active = AtomicInteger()

    override fun open(): PcmRecorder {
        opened.incrementAndGet()
        val current = active.incrementAndGet()
        maximumActive.updateAndGet { previous -> maxOf(previous, current) }
        return object : PcmRecorder {
            private var remaining = samplesPerRecorder
            private var isClosed = false
            override val routed: Boolean = this@TrackingRecorderFactory.routed

            override fun start() = Unit

            override fun read(buffer: ShortArray, offset: Int, length: Int): Int {
                if (remaining <= 0) return terminalCode
                val count = minOf(length, remaining)
                buffer.fill(sample, offset, offset + count)
                remaining -= count
                return count
            }

            override fun stop() = Unit

            override fun close() {
                if (isClosed) return
                isClosed = true
                active.decrementAndGet()
                closed.incrementAndGet()
            }
        }
    }
}

private class AlwaysDetectKeyword : KeywordDetector {
    var closed = false

    override fun accept(samples: ShortArray, count: Int): Boolean = true

    override fun reset() = Unit

    override fun close() {
        closed = true
    }
}
