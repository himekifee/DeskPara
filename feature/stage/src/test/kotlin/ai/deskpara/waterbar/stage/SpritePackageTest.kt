package ai.deskpara.waterbar.stage

import java.io.File
import javax.imageio.ImageIO
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpritePackageTest {
    private val root = locate("src/main/assets/character/v2")
    private val manifests = SpritePackage.MANIFEST_FILES.map { root.resolve("00manifest/$it").readText() }
    private val assets = root.resolve("assets").listFiles().orEmpty().map(File::getName).toSet()

    @Test
    fun `delivered package resolves every recipe with stable layer order and head grouping`() {
        val spritePackage = SpritePackage.parse(manifests, assets)
        AnimationRecipe.entries.forEach { recipe ->
            val plan = spritePackage.plan(recipe, 0)
            assertEquals(CharacterCanvas(2856, 1280, 12), plan.canvas)
            assertEquals(8, plan.placements.size)
            assertEquals(plan.placements.map { it.z }.sorted(), plan.placements.map { it.z })
            assertTrue(plan.placements.all { it.assetPath.removePrefix("assets/") in assets })
            assertFalse(plan.placements.first { it.layerId == "body" }.movesWithHead)
            assertTrue(plan.placements.first { it.layerId == "face" }.movesWithHead)
        }
    }

    @Test
    fun `blink speech and manifest head motion advance deterministically`() {
        val spritePackage = SpritePackage.parse(manifests, assets)
        val idleRest = spritePackage.plan(AnimationRecipe.IDLE, 0)
        val idleBlink = spritePackage.plan(AnimationRecipe.IDLE, 1_883)
        assertNotEquals(idleRest.asset("eyes"), idleBlink.asset("eyes"))

        val talkA = spritePackage.plan(AnimationRecipe.SPEAKING_NEUTRAL, 0)
        val talkB = spritePackage.plan(AnimationRecipe.SPEAKING_NEUTRAL, 83)
        assertNotEquals(talkA.asset("mouth"), talkB.asset("mouth"))
        assertNotEquals(talkA.headTransform, spritePackage.plan(AnimationRecipe.SPEAKING_NEUTRAL, 200).headTransform)
        repeat(20) { assertEquals(talkB, spritePackage.plan(AnimationRecipe.SPEAKING_NEUTRAL, 83)) }
    }

    @Test
    fun `available transitions play once before settling into the target state`() {
        val spritePackage = SpritePackage.parse(manifests, assets)
        val directThinking = spritePackage.plan(AnimationRecipe.THINKING, 0)
        val transitioning = spritePackage.plan(
            recipe = AnimationRecipe.THINKING,
            elapsedMs = 0,
            previousRecipe = AnimationRecipe.LISTENING,
        )
        assertNotEquals(directThinking.asset("eyebrow"), transitioning.asset("eyebrow"))
        assertEquals(
            directThinking,
            spritePackage.plan(
                recipe = AnimationRecipe.THINKING,
                elapsedMs = SPRITE_TRANSITION_MS,
                previousRecipe = AnimationRecipe.LISTENING,
            ),
        )

        val listeningTransitionEnd = spritePackage.plan(
            recipe = AnimationRecipe.LISTENING,
            elapsedMs = SPRITE_TRANSITION_MS - 1,
            previousRecipe = AnimationRecipe.IDLE,
        )
        assertEquals("assets/fronthair_listening_01.png", listeningTransitionEnd.asset("frontHair"))
    }

    @Test
    fun `legacy sprite package remains a valid fallback`() {
        val legacyRoot = locate("src/main/assets/character/v1")
        val legacyAssets = legacyRoot.resolve("assets").listFiles().orEmpty().map(File::getName).toSet()
        val legacyManifests = SpritePackage.MANIFEST_FILES.mapNotNull { filename ->
            legacyRoot.resolve("00manifest/$filename").takeIf(File::exists)?.readText()
        }
        val plan = SpritePackage.parse(legacyManifests, legacyAssets).plan(AnimationRecipe.THINKING, 0)
        assertFalse(plan.usedStaticFallback)
        assertTrue(plan.placements.all { it.assetPath.removePrefix("assets/") in legacyAssets })
    }

    @Test
    fun `missing delivered frame fails package admission`() {
        assertThrows(SpritePackageException::class.java) {
            SpritePackage.parse(manifests, assets - "mouth_2.png")
        }
    }

    @Test
    fun `cropped sprite assets retain complete in-canvas placement metadata`() {
        val origins = root.resolve("crop-origins.csv").readLines().associate { line ->
            val columns = line.split(',')
            columns[0] to IntPoint(columns[1].toInt(), columns[2].toInt())
        }
        assertEquals(assets, origins.keys)
        assets.forEach { name ->
            val image = ImageIO.read(root.resolve("assets/$name"))
            val origin = origins.getValue(name)
            assertTrue(origin.x >= 0 && origin.x + image.width <= 2856, name)
            assertTrue(origin.y >= 0 && origin.y + image.height <= 1280, name)
        }
    }

    @Test
    fun `delivered silhouette is normalized to the sprite canvas`() {
        val silhouette = ImageIO.read(root.resolve("silhouette.jpg"))
        assertEquals(2856, silhouette.width)
        assertEquals(1280, silhouette.height)
    }

    private fun RenderPlan.asset(layer: String): String = placements.first { it.layerId == layer }.assetPath

    private companion object {
        fun locate(relative: String): File = listOf(File(relative), File("feature/stage/$relative"))
            .firstOrNull(File::exists)
            ?: error("fixture not found: $relative")
    }
}
