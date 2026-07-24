package ai.deskpara.waterbar.conversation.audio

import android.content.res.AssetManager
import kotlinx.coroutines.CoroutineScope

object AndroidAudioRuntime {
    fun create(assetManager: AssetManager, scope: CoroutineScope): SingleOwnerAudio {
        val detector = assetManager.loadSherpaHotwordModelOrNull()?.let { model ->
            runCatching { SherpaKeywordDetector(assetManager, model) }.getOrNull()
        }
        return SingleOwnerAudio(
            scope = scope,
            recorderFactory = PcmRecorderFactory(AndroidPcmRecorder::create),
            keywordDetector = detector,
        )
    }

    @Deprecated("Use create; screen-start capture remains available without a hotword model")
    fun createOrNull(assetManager: AssetManager, scope: CoroutineScope): SingleOwnerAudio = create(assetManager, scope)
}
