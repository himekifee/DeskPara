package ai.deskpara.waterbar.conversation.audio.playback

import android.content.Context
import android.content.res.AssetManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

class AssetFallbackWavSource(
    private val assets: AssetManager,
    private val path: String? = null,
) : FallbackWavSource {
    override fun load(): ByteArray? = listOfNotNull(path, PRODUCTION_FALLBACK, PLACEHOLDER_FALLBACK)
        .asSequence()
        .mapNotNull { candidate ->
            runCatching {
                assets.open(candidate).use { input ->
                    val bytes = input.readNBytes(CharacterPlaybackPort.MAX_STORED_WAV_BYTES + 1)
                    bytes.takeIf { it.size <= CharacterPlaybackPort.MAX_STORED_WAV_BYTES }
                }
            }.getOrNull()
        }
        .firstOrNull()

    private companion object {
        const val PRODUCTION_FALLBACK = "demo/production/fallback.wav"
        const val PLACEHOLDER_FALLBACK = "demo/fallback-placeholder.wav"
    }
}

class AndroidWavPlayer @Inject constructor(
    @ApplicationContext context: Context,
) : WavPlayer {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val lock = Any()
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change ->
            if (change <= AudioManager.AUDIOFOCUS_LOSS) stop()
        }
        .build()
    private var active: Active? = null

    override suspend fun play(file: File): Boolean = suspendCancellableCoroutine { continuation ->
        if (audioManager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            continuation.resume(false)
            return@suspendCancellableCoroutine
        }
        val player = MediaPlayer()
        val session = Active(player, continuation)
        synchronized(lock) {
            if (active != null) {
                audioManager.abandonAudioFocusRequest(focusRequest)
                player.release()
                continuation.resume(false)
                return@suspendCancellableCoroutine
            }
            active = session
        }
        continuation.invokeOnCancellation { finish(session, false, resume = false) }
        player.setAudioAttributes(attributes)
        player.setOnCompletionListener { finish(session, true) }
        player.setOnErrorListener { _, _, _ ->
            finish(session, false)
            true
        }
        try {
            player.setDataSource(file.absolutePath)
            player.prepare()
            player.start()
        } catch (_: RuntimeException) {
            finish(session, false)
        } catch (_: java.io.IOException) {
            finish(session, false)
        }
    }

    override fun stop() {
        val session = synchronized(lock) { active } ?: return
        finish(session, false)
    }

    private fun finish(session: Active, success: Boolean, resume: Boolean = true) {
        val owned = synchronized(lock) {
            if (active !== session) false else {
                active = null
                true
            }
        }
        if (!owned) return
        runCatching { session.player.stop() }
        runCatching { session.player.reset() }
        runCatching { session.player.release() }
        audioManager.abandonAudioFocusRequest(focusRequest)
        if (resume && session.continuation.isActive) session.continuation.resume(success)
    }

    private data class Active(
        val player: MediaPlayer,
        val continuation: CancellableContinuation<Boolean>,
    )
}
