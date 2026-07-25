package ai.deskpara.waterbar.conversation.audio.playback

import android.content.res.AssetManager
import ai.deskpara.waterbar.contracts.MagicAudio
import ai.deskpara.waterbar.conversation.PlaybackPort
import ai.deskpara.waterbar.conversation.PortResult
import ai.deskpara.waterbar.conversation.RuntimeFailure
import ai.deskpara.waterbar.conversation.audio.SingleOwnerAudio
import ai.deskpara.waterbar.gateway.tts.TtsGateway
import ai.deskpara.waterbar.gateway.tts.TtsRequest
import ai.deskpara.waterbar.gateway.tts.TtsResult
import ai.deskpara.waterbar.gateway.tts.WavValidation
import ai.deskpara.waterbar.domain.EffectToken
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

fun interface PlaybackAudioGate {
    suspend fun setPlaybackActive(active: Boolean)
}

class SingleOwnerPlaybackAudioGate(private val audio: SingleOwnerAudio) : PlaybackAudioGate {
    override suspend fun setPlaybackActive(active: Boolean) {
        if (active) audio.playbackStarted() else audio.playbackEnded()
    }
}

fun interface MouthCycle {
    fun setSpeaking(active: Boolean)

    companion object {
        val NONE = MouthCycle { }
    }
}

fun interface FallbackWavSource {
    fun load(): ByteArray?
}

fun interface MagicAudioSource {
    fun load(audio: MagicAudio): ByteArray?

    companion object {
        val NONE = MagicAudioSource { null }
    }
}

class AssetMagicAudioSource(private val assets: AssetManager) : MagicAudioSource {
    override fun load(audio: MagicAudio): ByteArray? = runCatching {
        assets.open("magic/${audio.assetName()}.wav").use { input ->
            input.readNBytes(CharacterPlaybackPort.MAX_STORED_WAV_BYTES + 1)
                .takeIf { it.size <= CharacterPlaybackPort.MAX_STORED_WAV_BYTES }
        }
    }.getOrNull()

    private fun MagicAudio.assetName(): String = when (this) {
        MagicAudio.MOEMOE -> "moemoe"
        MagicAudio.NYANYA -> "nyanya"
        MagicAudio.OISHIKUNARE -> "oishikunare"
        MagicAudio.MOEMOEKYUUN -> "moemoekyuun"
    }
}

interface WavPlayer {
    suspend fun play(file: File): Boolean
    fun stop()
}

class CharacterPlaybackPort(
    private val tts: TtsGateway,
    private val store: EphemeralTtsWavStore,
    private val player: WavPlayer,
    private val audioGate: PlaybackAudioGate,
    private val fallback: FallbackWavSource,
    private val magicAudioSource: MagicAudioSource = MagicAudioSource.NONE,
    private val mouthCycle: MouthCycle = MouthCycle.NONE,
    private val dwell: suspend (Long) -> Unit = { delay(it) },
    private val effectId: () -> String = { UUID.randomUUID().toString() },
) : PlaybackPort {
    private val stateLock = Any()
    private var activeFile: File? = null
    private var activeCompletion: CompletableDeferred<Unit>? = null
    private var stopRequested = false

    override suspend fun play(token: EffectToken, reply: String): PortResult<Unit> =
        play(reply, "${token.generation.value}:${token.turn.value}:${token.effectId.value}")

    suspend fun play(reply: String): PortResult<Unit> = play(reply, effectId())

    override suspend fun playMagicAudio(token: EffectToken, audio: MagicAudio): PortResult<Unit> {
        val completion = beginPlayback()
        var gateActive = false
        var mouthActive = false
        try {
            audioGate.setPlaybackActive(true)
            gateActive = true
            mouthCycle.setSpeaking(true)
            mouthActive = true
            val played = playBytes(runCatching { magicAudioSource.load(audio) }.getOrNull())
            return if (played) PortResult.Success(Unit) else PortResult.Failure(RuntimeFailure.TTS_FAILED)
        } catch (cancelled: CancellationException) {
            player.stop()
            throw cancelled
        } finally {
            finishPlayback(completion, gateActive, mouthActive)
        }
    }

    private suspend fun play(reply: String, requestId: String): PortResult<Unit> {
        require(reply.isNotBlank() && reply.codePointCount(0, reply.length) in 1..80)
        require('\r' !in reply && '\n' !in reply)
        val completion = beginPlayback()
        var gateActive = false
        var mouthActive = false
        try {
            audioGate.setPlaybackActive(true)
            gateActive = true
            mouthCycle.setSpeaking(true)
            mouthActive = true
            val live = when (val result = tts.synthesize(TtsRequest(reply, requestId))) {
                is TtsResult.Success -> result.wav
                is TtsResult.Failure -> null
            }
            val livePlayed = playBytes(live)
            val fallbackPlayed = livePlayed || (!isStopRequested() && playBytes(runCatching { fallback.load() }.getOrNull()))
            if (!fallbackPlayed && !isStopRequested()) dwell(silentDwellMs(reply))
            return PortResult.Success(Unit)
        } catch (cancelled: CancellationException) {
            player.stop()
            throw cancelled
        } finally {
            finishPlayback(completion, gateActive, mouthActive)
        }
    }

    override suspend fun stop(): PortResult<Unit> {
        val snapshot = synchronized(stateLock) {
            stopRequested = true
            activeCompletion to activeFile
        }
        player.stop()
        snapshot.second?.let(store::delete)
        snapshot.first?.let { withTimeoutOrNull(STOP_JOIN_MS) { it.await() } }
        return PortResult.Success(Unit)
    }

    private suspend fun playBytes(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.size > MAX_STORED_WAV_BYTES || !WavValidation.isPlayable(bytes)) return false
        val file = runCatching { store.write(bytes) }.getOrNull() ?: return false
        synchronized(stateLock) { activeFile = file }
        return try {
            player.play(file)
        } finally {
            synchronized(stateLock) { if (activeFile == file) activeFile = null }
            store.delete(file)
        }
    }

    private fun isStopRequested(): Boolean = synchronized(stateLock) { stopRequested }

    private fun beginPlayback(): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { completion ->
        synchronized(stateLock) {
            check(activeCompletion == null) { "playback already active" }
            activeCompletion = completion
            stopRequested = false
        }
    }

    private suspend fun finishPlayback(
        completion: CompletableDeferred<Unit>,
        gateActive: Boolean,
        mouthActive: Boolean,
    ) {
        player.stop()
        val file = synchronized(stateLock) {
            activeCompletion = null
            activeFile.also { activeFile = null }
        }
        file?.let(store::delete)
        try {
            if (mouthActive) mouthCycle.setSpeaking(false)
        } finally {
            try {
                if (gateActive) audioGate.setPlaybackActive(false)
            } finally {
                completion.complete(Unit)
            }
        }
    }

    companion object {
        const val STOP_JOIN_MS = 500L
        const val MAX_STORED_WAV_BYTES = 6 * 1024 * 1024

        fun silentDwellMs(reply: String): Long =
            (reply.codePointCount(0, reply.length) * 80L).coerceIn(1_200L, 6_000L)
    }
}
