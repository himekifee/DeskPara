package ai.deskpara.waterbar.stage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import java.io.Closeable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min

private const val PLACEHOLDER_CHARACTER_ROOT = "character/placeholder_v1"
private const val PRODUCTION_CHARACTER_ROOT = "character/production_v1"
private val SPRITE_CHARACTER_ROOTS = listOf("character/v2", "character/v1")
private const val SPRITE_CACHE_BYTES = 64L * 1024 * 1024

@Composable
fun CharacterStage(
    recipe: AnimationRecipe,
    modifier: Modifier = Modifier,
    blinkSeed: Long = 1,
    revealProgress: Float = 1f,
) {
    val context = LocalContext.current
    val runtime = remember(context) { AndroidCharacterRuntime(context.applicationContext) }
    val silhouetteBreathing = rememberInfiniteTransition(label = "silhouette-breathing")
    val silhouetteBreathPhase by silhouetteBreathing.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1_600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "silhouette-breath-phase",
    )
    var frame by remember { mutableStateOf<AndroidRenderFrame?>(null) }

    DisposableEffect(runtime) {
        onDispose { runtime.close() }
    }
    LaunchedEffect(runtime, recipe, blinkSeed) {
        var previous: AndroidRenderFrame? = null
        val previousRecipe = runtime.activate(recipe)
        val startedAt = System.nanoTime()
        try {
            while (isActive) {
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                val next = withContext(Dispatchers.IO) {
                    runtime.render(recipe, elapsedMs, blinkSeed, previousRecipe)
                }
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
        val current = frame
        val silhouette = runtime.silhouette
        val canvasWidth = current?.plan?.canvas?.width ?: silhouette?.width ?: return@Canvas
        val canvasHeight = current?.plan?.canvas?.height ?: silhouette?.height ?: return@Canvas
        val scale = min(size.width / canvasWidth, size.height / canvasHeight)
        val left = (size.width - canvasWidth * scale) / 2
        val top = (size.height - canvasHeight * scale) / 2
        withTransform({
            translate(left, top)
            scale(scale, scale, pivot = Offset.Zero)
        }) {
            fun drawLayers(alpha: Float = 1f, colorFilter: ColorFilter? = null) {
                val renderFrame = current ?: return
                renderFrame.plan.placements.zip(renderFrame.layers).forEach { (placement, layer) ->
                    val topLeft = Offset(
                        (placement.origin.x + layer.origin.x).toFloat(),
                        (placement.origin.y + layer.origin.y).toFloat(),
                    )
                    if (placement.movesWithHead) {
                        val head = renderFrame.plan.headTransform
                        withTransform({
                            translate(0f, head.translationY)
                            rotate(head.rotationDegrees, Offset(head.pivot.x.toFloat(), head.pivot.y.toFloat()))
                            scale(head.scale, head.scale, Offset(head.pivot.x.toFloat(), head.pivot.y.toFloat()))
                        }) {
                            drawImage(layer.bitmap.asImageBitmap(), topLeft = topLeft, alpha = alpha, colorFilter = colorFilter)
                        }
                    } else {
                        drawImage(layer.bitmap.asImageBitmap(), topLeft = topLeft, alpha = alpha, colorFilter = colorFilter)
                    }
                }
            }

            fun drawSilhouette(breathScale: Float, darkness: Float) {
                val center = Offset(canvasWidth / 2f, canvasHeight / 2f)
                withTransform({ scale(breathScale, breathScale, pivot = center) }) {
                    if (silhouette != null) {
                        drawImage(silhouette.asImageBitmap(), topLeft = Offset.Zero)
                    } else if (current != null) {
                        drawLayers(colorFilter = ColorFilter.tint(Color(0xFF10161B), BlendMode.SrcIn))
                    }
                }
                if (darkness > 0f) {
                    drawRect(
                        color = Color.Black.copy(alpha = darkness),
                        topLeft = Offset.Zero,
                        size = Size(canvasWidth.toFloat(), canvasHeight.toFloat()),
                    )
                }
            }

            val progress = revealProgress.coerceIn(0f, 1f)
            val idleWeight = 1f - progress
            val breathScale = 1f + silhouetteBreathPhase * 0.018f * idleWeight
            val darkness = (1f - silhouetteBreathPhase) * 0.52f * idleWeight
            when {
                current == null || progress <= 0f -> drawSilhouette(breathScale, darkness)
                progress >= 1f -> drawLayers()
                else -> {
                    drawSilhouette(breathScale, darkness)
                    val center = Offset(canvasWidth / 2f, canvasHeight / 2f)
                    val maxRadius = hypot(canvasWidth / 2f, canvasHeight / 2f)
                    val feather = canvasHeight * 0.16f
                    val easedProgress = FastOutSlowInEasing.transform(progress)
                    val outerRadius = (maxRadius + feather) * easedProgress
                    val innerRadius = (outerRadius - feather).coerceAtLeast(0f)

                    fun circle(radius: Float) = Path().apply {
                        addOval(
                            Rect(
                                left = center.x - radius,
                                top = center.y - radius,
                                right = center.x + radius,
                                bottom = center.y + radius,
                            ),
                        )
                    }

                    if (innerRadius > 0f) {
                        clipPath(circle(innerRadius)) { drawLayers() }
                    }
                    val softWidth = outerRadius - innerRadius
                    repeat(REVEAL_GRADIENT_STEPS) { index ->
                        val bandInner = innerRadius + softWidth * index / REVEAL_GRADIENT_STEPS
                        val bandOuter = innerRadius + softWidth * (index + 1) / REVEAL_GRADIENT_STEPS
                        val alpha = 1f - (index + 0.5f) / REVEAL_GRADIENT_STEPS
                        clipPath(circle(bandOuter)) {
                            if (bandInner > 0f) {
                                clipPath(circle(bandInner), clipOp = ClipOp.Difference) {
                                    drawLayers(alpha = alpha)
                                }
                            } else {
                                drawLayers(alpha = alpha)
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val REVEAL_GRADIENT_STEPS = 8

private class AndroidCharacterRuntime(context: Context) : Closeable {
    private val assets = context.assets
    private val spriteRuntime = SPRITE_CHARACTER_ROOTS.firstNotNullOfOrNull(::loadSpriteRuntime)
    private val spritePackage = spriteRuntime?.spritePackage
    private val characterRoot = when {
        spriteRuntime != null -> spriteRuntime.root
        runCatching { assets.open("$PRODUCTION_CHARACTER_ROOT/manifest.json").close() }.isSuccess -> PRODUCTION_CHARACTER_ROOT
        else -> PLACEHOLDER_CHARACTER_ROOT
    }
    private val spriteCropOrigins = spriteRuntime?.let { loadSpriteCropOrigins(it.root) }.orEmpty()
    val silhouette: Bitmap? = spriteRuntime?.root?.let { root ->
        runCatching { decodeBitmap("$root/silhouette.jpg") }.getOrNull()
    }
    private val cache = DecodedLayerCache(
        decoder = LayerDecoder(::decode),
        maxBytes = if (spritePackage != null) SPRITE_CACHE_BYTES else DecodedLayerCache.MAX_CACHE_BYTES,
    )
    private val legacyCompositor = if (spritePackage == null) {
        val manifest = assets.open("$characterRoot/manifest.json").bufferedReader().use {
            CharacterManifestParser.parse(it.readText())
        }
        LayeredCompositor(manifest, cache)
    } else {
        null
    }
    private var activeRecipe: AnimationRecipe? = null

    @Synchronized
    fun activate(recipe: AnimationRecipe): AnimationRecipe? {
        if (activeRecipe == recipe) return null
        val previous = activeRecipe
        activeRecipe = recipe
        return previous
    }

    fun render(
        recipe: AnimationRecipe,
        elapsedMs: Long,
        blinkSeed: Long,
        previousRecipe: AnimationRecipe?,
    ): AndroidRenderFrame? {
        val acquired = if (spritePackage != null) {
            acquire(spritePackage.plan(recipe, elapsedMs, previousRecipe))
                ?: acquire(spritePackage.plan(AnimationRecipe.IDLE, 0))
        } else {
            legacyCompositor?.prepare(recipe, elapsedMs, blinkSeed)
        } ?: return null
        val layers = acquired.leases.map { it.layer as AndroidDecodedLayer }
        return AndroidRenderFrame(acquired.plan, layers, acquired)
    }

    override fun close() {
        cache.trimMemory()
        cache.close()
    }

    private fun acquire(plan: RenderPlan): AcquiredRender? {
        val leases = mutableListOf<DecodedLayerCache.Lease>()
        plan.placements.forEach { placement ->
            val lease = cache.acquire(placement.assetPath, placement.size)
            if (lease == null) {
                leases.asReversed().forEach(DecodedLayerCache.Lease::close)
                return null
            }
            leases += lease
        }
        return AcquiredRender(plan, leases)
    }

    private fun decode(path: String): DecodedLayer {
        val bitmap = decodeBitmap("$characterRoot/$path")
        return AndroidDecodedLayer(bitmap, spriteCropOrigins[path] ?: IntPoint(0, 0))
    }

    private fun decodeBitmap(path: String): Bitmap = assets.open(path).use { input ->
        BitmapFactory.decodeStream(
            input,
            null,
            BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
            },
        ) ?: error("Unable to decode character layer")
    }

    private fun loadSpriteRuntime(root: String): SpriteRuntime? = runCatching {
        val availableAssets = assets.list("$root/assets").orEmpty().toSet()
        val availableManifests = assets.list("$root/00manifest").orEmpty().toSet()
        val manifestFiles = SpritePackage.MANIFEST_FILES.filter(availableManifests::contains)
        check(manifestFiles.isNotEmpty())
        val manifests = manifestFiles.map { filename ->
            assets.open("$root/00manifest/$filename").bufferedReader().use { it.readText() }
        }
        SpriteRuntime(root, SpritePackage.parse(manifests, availableAssets))
    }.getOrNull()

    private data class SpriteRuntime(
        val root: String,
        val spritePackage: SpritePackage,
    )

    private fun loadSpriteCropOrigins(root: String): Map<String, IntPoint> = assets
        .open("$root/crop-origins.csv")
        .bufferedReader()
        .useLines { lines ->
            lines.filter(String::isNotBlank).associate { line ->
                val columns = line.split(',')
                require(columns.size == 3) { "Invalid sprite crop metadata" }
                "assets/${columns[0]}" to IntPoint(columns[1].toInt(), columns[2].toInt())
            }
        }
}

private class AndroidDecodedLayer(val bitmap: Bitmap, override val origin: IntPoint) : DecodedLayer {
    override val width: Int = bitmap.width
    override val height: Int = bitmap.height
    override val byteCount: Long = bitmap.allocationByteCount.toLong()

    override fun close() {
        // Compose may still be recording the previous display list after a cache eviction.
        // Dropping references lets Android reclaim the bitmap without invalidating that frame.
    }
}

private class AndroidRenderFrame(
    val plan: RenderPlan,
    val layers: List<AndroidDecodedLayer>,
    private val acquired: AcquiredRender,
) : Closeable {
    override fun close() {
        acquired.close()
    }
}
