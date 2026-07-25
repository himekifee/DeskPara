package ai.deskpara.waterbar.conversation.audio.playback

import ai.deskpara.waterbar.contracts.MagicAudio
import ai.deskpara.waterbar.conversation.PortResult
import ai.deskpara.waterbar.gateway.tts.TtsFailure
import ai.deskpara.waterbar.gateway.tts.TtsGateway
import ai.deskpara.waterbar.gateway.tts.TtsRequest
import ai.deskpara.waterbar.gateway.tts.TtsResult
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class CharacterPlaybackPortTest {
    @TempDir
    lateinit var temporary: File

    @Test
    fun serviceWavPlaysOnceWithSuppressionMouthCycleAndDeletion() = runBlocking {
        val events = CopyOnWriteArrayList<String>()
        val gateway = FakeTts(TtsResult.Success(playableWav()))
        val player = FakePlayer(events)
        val store = EphemeralTtsWavStore(File(temporary, "tts"))
        val port = port(gateway, player, store, events)

        assertEquals(PortResult.Success(Unit), port.play("收到，慢慢来。"))

        assertEquals(1, gateway.requests.size)
        assertEquals("effect-14", gateway.requests.single().effectId)
        assertEquals(1, player.played.size)
        assertTrue(player.played.single().contentEquals(playableWav()))
        assertEquals(listOf("audio:true", "mouth:true", "play", "mouth:false", "audio:false"), events)
        assertEquals(0, store.retainedCount())
        assertTrue(File(temporary, "tts").listFiles().isNullOrEmpty())
    }

    @Test
    fun timeoutUsesApprovedFallbackAndNeverSystemTts() = runBlocking {
        val events = CopyOnWriteArrayList<String>()
        val gateway = FakeTts(TtsResult.Failure(TtsFailure.TIMEOUT))
        val player = FakePlayer(events)
        val store = EphemeralTtsWavStore(File(temporary, "fallback"))
        val fallback = playableWav(sampleCount = 8)
        val port = port(gateway, player, store, events, fallback)

        assertEquals(PortResult.Success(Unit), port.play("网络慢了。"))

        assertEquals(1, gateway.requests.size)
        assertEquals(1, player.played.size)
        assertTrue(player.played.single().contentEquals(fallback))
        assertTrue(File(temporary, "fallback").listFiles().isNullOrEmpty())
    }

    @Test
    fun prerecordedMagicAudioUsesPackagedBytesWithoutCallingTts() = runBlocking {
        val events = CopyOnWriteArrayList<String>()
        val gateway = FakeTts(TtsResult.Failure(TtsFailure.SERVER_ERROR))
        val player = FakePlayer(events)
        val store = EphemeralTtsWavStore(File(temporary, "magic"))
        val cue = playableWav(sampleCount = 24)
        val port = CharacterPlaybackPort(
            tts = gateway,
            store = store,
            player = player,
            audioGate = PlaybackAudioGate { active -> events += "audio:$active" },
            fallback = FallbackWavSource { null },
            magicAudioSource = MagicAudioSource { cue },
        )

        val token = ai.deskpara.waterbar.domain.EffectToken(
            ai.deskpara.waterbar.domain.SessionGeneration(1),
            ai.deskpara.waterbar.domain.TurnOrdinal(2),
            ai.deskpara.waterbar.domain.EffectId(3),
        )
        assertEquals(PortResult.Success(Unit), port.playMagicAudio(token, MagicAudio.NYANYA))
        assertTrue(gateway.requests.isEmpty())
        assertTrue(player.played.single().contentEquals(cue))
        assertTrue(File(temporary, "magic").listFiles().isNullOrEmpty())
    }

    @Test
    fun corruptFallbackUsesDeterministicSubtitleDwell() = runBlocking {
        val dwell = mutableListOf<Long>()
        val gateway = FakeTts(TtsResult.Failure(TtsFailure.INVALID_WAV))
        val player = FakePlayer(mutableListOf())
        val store = EphemeralTtsWavStore(File(temporary, "subtitle"))
        val port = CharacterPlaybackPort(
            tts = gateway,
            store = store,
            player = player,
            audioGate = PlaybackAudioGate { },
            fallback = FallbackWavSource { "corrupt".encodeToByteArray() },
            dwell = { dwell += it },
            effectId = { "effect-subtitle" },
        )

        assertEquals(PortResult.Success(Unit), port.play("短句。"))

        assertEquals(listOf(1_200L), dwell)
        assertTrue(player.played.isEmpty())
        assertEquals(1_200L, CharacterPlaybackPort.silentDwellMs("a"))
        assertEquals(6_000L, CharacterPlaybackPort.silentDwellMs("字".repeat(80)))
    }

    @Test
    fun stopReleasesPlayerBeforeJoinAndDoesNotStartFallback() = runBlocking {
        val events = CopyOnWriteArrayList<String>()
        val player = FakePlayer(events, block = true)
        val store = EphemeralTtsWavStore(File(temporary, "stop"))
        val port = port(FakeTts(TtsResult.Success(playableWav())), player, store, events)

        val playback = async { port.play("现在停止。") }
        player.started.await()
        assertEquals(PortResult.Success(Unit), port.stop())
        assertEquals(PortResult.Success(Unit), playback.await())

        assertTrue(player.stopCalls >= 1)
        assertEquals(1, player.played.size)
        assertFalse(events.contains("dwell"))
        assertTrue(File(temporary, "stop").listFiles().isNullOrEmpty())
    }

    @Test
    fun storeCleansTrackedAndOrphanWavFilesOnlyInsideItsRoot() {
        val root = File(temporary, "cleanup")
        val store = EphemeralTtsWavStore(root)
        val tracked = store.write(playableWav())
        val orphan = File(root, "orphan.wav").apply { writeBytes(playableWav()) }
        val unrelated = File(root, "keep.txt").apply { writeText("non-content marker") }
        val outside = File(temporary, "outside.wav").apply { writeBytes(playableWav()) }

        assertEquals(setOf("tts_wav"), store.cleanup())
        assertFalse(tracked.exists())
        assertFalse(orphan.exists())
        assertTrue(unrelated.exists())
        assertTrue(outside.exists())
        assertFalse(store.delete(outside))
    }

    private fun port(
        gateway: FakeTts,
        player: FakePlayer,
        store: EphemeralTtsWavStore,
        events: MutableList<String>,
        fallback: ByteArray = playableWav(sampleCount = 4),
    ): CharacterPlaybackPort = CharacterPlaybackPort(
        tts = gateway,
        store = store,
        player = player,
        audioGate = PlaybackAudioGate { active -> events += "audio:$active" },
        fallback = FallbackWavSource { fallback },
        mouthCycle = MouthCycle { active -> events += "mouth:$active" },
        dwell = { events += "dwell" },
        effectId = { "effect-14" },
    )

    private class FakeTts(private val result: TtsResult) : TtsGateway {
        val requests = mutableListOf<TtsRequest>()
        override suspend fun synthesize(request: TtsRequest): TtsResult {
            requests += request
            return result
        }
    }

    private class FakePlayer(
        private val events: MutableList<String>,
        private val block: Boolean = false,
    ) : WavPlayer {
        val played = mutableListOf<ByteArray>()
        val started = CompletableDeferred<Unit>()
        private var release = CompletableDeferred<Unit>()
        var stopCalls = 0

        override suspend fun play(file: File): Boolean {
            events += "play"
            played += file.readBytes()
            started.complete(Unit)
            if (block) {
                release.await()
                return false
            }
            return true
        }

        override fun stop() {
            stopCalls += 1
            release.complete(Unit)
        }
    }
}

private fun playableWav(sampleCount: Int = 16): ByteArray {
    val dataSize = sampleCount * 2
    return ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".encodeToByteArray())
        putInt(36 + dataSize)
        put("WAVEfmt ".encodeToByteArray())
        putInt(16)
        putShort(1.toShort())
        putShort(1.toShort())
        putInt(16_000)
        putInt(32_000)
        putShort(2.toShort())
        putShort(16.toShort())
        put("data".encodeToByteArray())
        putInt(dataSize)
        repeat(sampleCount) { putShort(0.toShort()) }
    }.array()
}
