package ai.deskpara.waterbar.stage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import java.io.Closeable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.min

private const val PLACEHOLDER_CHARACTER_ROOT = "character/placeholder_v1"
private const val PRODUCTION_CHARACTER_ROOT = "character/production_v1"

@Composable
fun CharacterStage(
    recipe: AnimationRecipe,
    modifier: Modifier = Modifier,
    blinkSeed: Long = 1,
) {
    val context = LocalContext.current
    val runtime = remember(context) { AndroidCharacterRuntime(context.applicationContext) }
    var frame by remember { mutableStateOf<AndroidRenderFrame?>(null) }

    DisposableEffect(runtime) {
        onDispose { runtime.close() }
    }
    LaunchedEffect(runtime, recipe, blinkSeed) {
        var previous: AndroidRenderFrame? = null
        val startedAt = System.nanoTime()
        try {
            while (isActive) {
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                val next = withContext(Dispatchers.IO) { runtime.render(recipe, elapsedMs, blinkSeed) }
                frame = next
                previous?.close()
                previous = next
                delay(1_000L / 12)
            }
        } finally {
            previous?.close()
        }
    }

    Canvas(modifier.fillMaxSize()) {
        val current = frame ?: return@Canvas
        val canvas = current.plan.canvas
        val scale = min(size.width / canvas.width, size.height / canvas.height)
        val left = (size.width - canvas.width * scale) / 2
        val top = (size.height - canvas.height * scale) / 2
        withTransform({
            translate(left, top)
            scale(scale, scale, pivot = Offset.Zero)
        }) {
            current.plan.placements.zip(current.bitmaps).forEach { (placement, bitmap) ->
                drawImage(bitmap.asImageBitmap(), topLeft = Offset(placement.origin.x.toFloat(), placement.origin.y.toFloat()))
            }
        }
    }
}

private class AndroidCharacterRuntime(context: Context) : Closeable {
    private val assets = context.assets
    private val characterRoot = if (runCatching { assets.open("$PRODUCTION_CHARACTER_ROOT/manifest.json").close() }.isSuccess) {
        PRODUCTION_CHARACTER_ROOT
    } else {
        PLACEHOLDER_CHARACTER_ROOT
    }
    private val manifest = assets.open("$characterRoot/manifest.json").bufferedReader().use {
        CharacterManifestParser.parse(it.readText())
    }
    private val cache = DecodedLayerCache(LayerDecoder(::decode))
    private val compositor = LayeredCompositor(manifest, cache)

    fun render(recipe: AnimationRecipe, elapsedMs: Long, blinkSeed: Long): AndroidRenderFrame? {
        val acquired = compositor.prepare(recipe, elapsedMs, blinkSeed) ?: return null
        val bitmaps = acquired.leases.map { (it.layer as AndroidDecodedLayer).bitmap }
        return AndroidRenderFrame(acquired.plan, bitmaps, acquired)
    }

    override fun close() {
        cache.trimMemory()
        cache.close()
    }

    private fun decode(path: String): DecodedLayer {
        val bitmap = assets.open("$characterRoot/$path").use { input ->
            BitmapFactory.decodeStream(
                input,
                null,
                BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inScaled = false
                },
            ) ?: error("Unable to decode character layer")
        }
        return AndroidDecodedLayer(bitmap)
    }
}

private class AndroidDecodedLayer(val bitmap: Bitmap) : DecodedLayer {
    override val width: Int = bitmap.width
    override val height: Int = bitmap.height
    override val byteCount: Long = bitmap.allocationByteCount.toLong()

    override fun close() {
        bitmap.recycle()
    }
}

private class AndroidRenderFrame(
    val plan: RenderPlan,
    val bitmaps: List<Bitmap>,
    private val acquired: AcquiredRender,
) : Closeable {
    override fun close() {
        acquired.close()
    }
}
