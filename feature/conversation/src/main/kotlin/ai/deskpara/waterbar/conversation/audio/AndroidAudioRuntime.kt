package ai.deskpara.waterbar.conversation.audio

import android.content.res.AssetManager
import kotlinx.coroutines.CoroutineScope

object AndroidAudioRuntime {
    fun createOrNull(assetManager: AssetManager, scope: CoroutineScope): SingleOwnerAudio? {
        val model = assetManager.loadSherpaHotwordModelOrNull() ?: return null
        val detector = runCatching { SherpaKeywordDetector(assetManager, model) }.getOrNull() ?: return null
        return SingleOwnerAudio(
            scope = scope,
            recorderFactory = PcmRecorderFactory(AndroidPcmRecorder::create),
            keywordDetector = detector,
        )
    }
}
