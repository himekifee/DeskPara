package ai.deskpara.waterbar.stage

import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LayeredCompositorTest {
    private val assetRoot = locate("src/main/assets/character/placeholder_v1")
    private val manifest = CharacterManifestParser.parse(File(assetRoot, "manifest.json").readText())

    @Test
    fun `manifest and every referenced png preserve dimensions z order and fixed origins`() {
        assertEquals(CharacterCanvas(2856, 1280, 12), manifest.canvas)
        assertEquals(manifest.layers.sortedBy { it.z }, manifest.layers)
        assertEquals(AnimationRecipe.entries.toSet(), manifest.recipes.keys)

        manifest.layers.forEach { layer ->
            val frames = layer.sequences.values.flatMap { it.frames }.distinct()
            frames.forEach { path ->
                val image = ImageIO.read(File(assetRoot, path))
                assertEquals(layer.size.width, image.width, path)
                assertEquals(layer.size.height, image.height, path)
                assertTrue(image.colorModel.hasAlpha() || layer.id == "background", path)
            }
        }
    }

    @Test
    fun `render plans keep static layers fixed and update only the due mouth frame`() {
        val cache = DecodedLayerCache(ImageDecoder(assetRoot), 96L * 1024 * 1024)
        val compositor = LayeredCompositor(manifest, cache)
        val first = compositor.plan(AnimationRecipe.SPEAKING_NEUTRAL, 0, 42)
        val second = compositor.plan(AnimationRecipe.SPEAKING_NEUTRAL, 120, 42)
        assertEquals(first.placements.map { it.z }, first.placements.map { it.z }.sorted())

        val changed = first.placements.zip(second.placements)
            .filter { (a, b) -> a.assetPath != b.assetPath }
            .map { it.first.layerId }
        assertEquals(listOf("mouth"), changed)
        first.placements.zip(second.placements).forEach { (a, b) ->
            assertEquals(a.origin, b.origin)
            assertEquals(a.size, b.size)
        }
    }

    @Test
    fun `seeded blink is deterministic and bounded to the eyes layer`() {
        val compositor = LayeredCompositor(manifest, DecodedLayerCache(ImageDecoder(assetRoot)))
        val seed = 77L
        val blinkTime = (2_500L..6_000L).first { elapsed ->
            compositor.plan(AnimationRecipe.IDLE, elapsed, seed).placements
                .first { it.layerId == "eyes" }.assetPath != "eyes/eyes__open__000.png"
        }
        val first = compositor.plan(AnimationRecipe.IDLE, blinkTime, seed)
        repeat(100) { assertEquals(first, compositor.plan(AnimationRecipe.IDLE, blinkTime, seed)) }

        val normal = compositor.plan(AnimationRecipe.IDLE, 0, seed)
        val changed = normal.placements.zip(first.placements).filter { (a, b) -> a.assetPath != b.assetPath }
        assertEquals(listOf("eyes"), changed.map { it.first.layerId })
    }

    @Test
    fun `decode failure falls back to complete static idle without leaking primary leases`() {
        val closed = mutableMapOf<String, AtomicInteger>()
        val failingDecoder = LayerDecoder { path ->
            if (path == "mouth/mouth__talk_a__000.png") error("synthetic corrupt png")
            imageLayer(File(assetRoot, path), closed.getOrPut(path) { AtomicInteger() })
        }
        val cache = DecodedLayerCache(failingDecoder)
        val compositor = LayeredCompositor(manifest, cache)
        val prepared = compositor.prepare(AnimationRecipe.SPEAKING_NEUTRAL, 0, 1)
        requireNotNull(prepared)
        assertTrue(prepared.plan.usedStaticFallback)
        assertEquals(AnimationRecipe.IDLE, prepared.plan.recipe)
        assertEquals(manifest.layers.size, prepared.leases.size)
        prepared.close()
        cache.trimMemory()
        assertEquals(0, cache.decodedBytes)
        assertTrue(closed.values.all { it.get() == 1 })
    }

    @Test
    fun `cache stays bounded and never closes an in-use layer`() {
        val closed = mutableMapOf<String, AtomicInteger>()
        val decoder = LayerDecoder { path -> FakeLayer(2, 5, 40, closed.getOrPut(path) { AtomicInteger() }) }
        val cache = DecodedLayerCache(decoder, maxBytes = 80)
        val size = IntSize(2, 5)
        val a = requireNotNull(cache.acquire("a", size))
        val b = requireNotNull(cache.acquire("b", size))
        assertEquals(80, cache.decodedBytes)
        a.close()
        val c = requireNotNull(cache.acquire("c", size))
        assertEquals(80, cache.decodedBytes)
        assertEquals(1, closed.getValue("a").get())
        assertEquals(0, closed.getValue("b").get())
        assertNull(cache.acquire("oversize", IntSize(2, 5)).also { it?.close() })
        assertTrue(cache.decodedBytes <= cache.maxBytes)
        b.close()
        c.close()
        cache.trimMemory()
        assertEquals(0, cache.decodedBytes)
    }

    @Test
    fun `dynamic bounds fixtures match the manifest and color math matches published goldens`() {
        val dynamicJson = File(locate("src/test/resources/visual"), "dynamic_bounds_v1.json").readText()
        listOf("eyes", "brows", "mouth", "cheeks", "effects").forEach { id ->
            val layer = manifest.layers.first { it.id == id }
            assertTrue(dynamicJson.contains("\"$id\""))
            assertTrue(dynamicJson.contains("\"x\": ${layer.origin.x}"))
            assertTrue(dynamicJson.contains("\"width\": ${layer.size.width}"))
        }
        assertTrue(File(locate("src/test/resources/visual"), "face_mask_v1.png").isFile)
        assertTrue(File(locate("src/test/resources/visual"), "seam_pairs_v1.json").isFile)

        val white = ColorScience.srgb8ToLab(255, 255, 255)
        val black = ColorScience.srgb8ToLab(0, 0, 0)
        assertTrue(abs(white.l - 100.0) < 0.001)
        assertTrue(abs(white.a) < 0.001)
        assertTrue(abs(white.b) < 0.001)
        assertTrue(abs(black.l) < 0.001)
        val delta = ColorScience.ciede2000(
            LabColor(50.0, 2.6772, -79.7751),
            LabColor(50.0, 0.0, -82.7485),
        )
        assertTrue(abs(delta - 2.0425) < 0.0001, "delta=$delta")
    }

    private class ImageDecoder(private val root: File) : LayerDecoder {
        override fun decode(assetPath: String): DecodedLayer = imageLayer(File(root, assetPath), AtomicInteger())
    }

    private class FakeLayer(
        override val width: Int,
        override val height: Int,
        override val byteCount: Long,
        private val closeCount: AtomicInteger,
    ) : DecodedLayer {
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private companion object {
        fun imageLayer(file: File, closeCount: AtomicInteger): DecodedLayer {
            val image: BufferedImage = requireNotNull(ImageIO.read(file))
            return FakeLayer(image.width, image.height, image.width.toLong() * image.height * 4, closeCount)
        }

        fun locate(relative: String): File {
            val candidates = listOf(File(relative), File("feature/stage/$relative"))
            return candidates.firstOrNull(File::exists)
                ?: error("fixture not found: $relative from ${File(".").absolutePath}")
        }
    }
}
