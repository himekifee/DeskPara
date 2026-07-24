package ai.deskpara.waterbar.conversation.audio

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

data class SherpaHotwordModel(
    val encoder: String,
    val decoder: String,
    val joiner: String,
    val tokens: String,
    val keywords: String,
)

class SherpaKeywordDetector(
    assetManager: AssetManager,
    model: SherpaHotwordModel,
) : KeywordDetector {
    private val spotter = KeywordSpotter(
        assetManager,
        KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = AUDIO_SAMPLE_RATE_HZ, featureDim = 80, dither = 0f),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = model.encoder,
                    decoder = model.decoder,
                    joiner = model.joiner,
                ),
                tokens = model.tokens,
                numThreads = 2,
                debug = false,
                provider = "cpu",
            ),
            keywordsFile = model.keywords,
            keywordsScore = 1.5f,
            keywordsThreshold = 0.25f,
        ),
    )
    private var stream: OnlineStream = spotter.createStream()

    override fun accept(samples: ShortArray, count: Int): Boolean {
        require(count in 0..samples.size)
        if (count == 0) return false
        val waveform = FloatArray(count) { index -> samples[index] / 32768f }
        stream.acceptWaveform(waveform, AUDIO_SAMPLE_RATE_HZ)
        while (spotter.isReady(stream)) spotter.decode(stream)
        return spotter.getResult(stream).keyword.isNotBlank()
    }

    override fun reset() {
        spotter.reset(stream)
    }

    override fun close() {
        stream.release()
        spotter.release()
    }
}
