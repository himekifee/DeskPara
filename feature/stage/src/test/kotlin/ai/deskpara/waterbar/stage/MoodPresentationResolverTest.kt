package ai.deskpara.waterbar.stage

import ai.deskpara.waterbar.contracts.Mood
import java.io.File
import java.lang.reflect.Modifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MoodPresentationResolverTest {
    private val profileJson = loadProfile()
    private val resolver = MoodPresentationResolver.parse(profileJson)

    @Test
    fun `all moods and states resolve deterministically one hundred times`() {
        Mood.entries.forEach { mood ->
            PresentationDomainState.entries.forEach { state ->
                val expected = resolver.resolve(mood, state, LockedDirection.RIGHT)
                repeat(100) {
                    assertEquals(expected, resolver.resolve(mood, state, LockedDirection.RIGHT))
                }
            }
        }
    }

    @Test
    fun `mood mapping and state override restoration are exact`() {
        assertEquals(AnimationRecipe.SPEAKING_NEUTRAL, resolver.resolve(Mood.NEUTRAL, PresentationDomainState.SPEAKING).recipe)
        assertEquals(AnimationRecipe.SPEAKING_GRUMPY, resolver.resolve(Mood.ANNOYED_CUTE, PresentationDomainState.SPEAKING).recipe)
        assertEquals(AnimationRecipe.COMFORT, resolver.resolve(Mood.SOFT, PresentationDomainState.SPEAKING).recipe)
        assertEquals(AnimationRecipe.CELEBRATE, resolver.resolve(Mood.HAPPY, PresentationDomainState.SPEAKING).recipe)
        assertEquals(AnimationRecipe.QUIET, resolver.resolve(Mood.QUIET, PresentationDomainState.SPEAKING).recipe)
        assertEquals(AnimationRecipe.ERROR, resolver.resolve(Mood.CONFUSED, PresentationDomainState.SPEAKING).recipe)
        assertEquals(AnimationRecipe.COMFORT, resolver.resolve(Mood.SUPPORTIVE, PresentationDomainState.SPEAKING).recipe)

        val override = resolver.resolve(Mood.HAPPY, PresentationDomainState.PERCEIVING)
        assertEquals(PresentationResolution(AnimationRecipe.THINKING, SemanticEarAction.LISTEN, DirectionGaze.CENTER), override)
        assertEquals(AnimationRecipe.CELEBRATE, resolver.resolve(Mood.HAPPY, PresentationDomainState.SPEAKING).recipe)
    }

    @Test
    fun `domain override table covers every reducer presentation state`() {
        val expected = mapOf(
            PresentationDomainState.STARTING to AnimationRecipe.ORIENTING,
            PresentationDomainState.REQUESTING_TURN to AnimationRecipe.THINKING,
            PresentationDomainState.SILENT_REPLY to AnimationRecipe.QUIET,
            PresentationDomainState.CAPTURING_AUDIO to AnimationRecipe.LISTENING,
            PresentationDomainState.CAPTURING_VISUAL to AnimationRecipe.CAMERA_READY,
            PresentationDomainState.CAPTURING_AUDIO_VISUAL to AnimationRecipe.CAMERA_READY,
            PresentationDomainState.PERCEIVING to AnimationRecipe.THINKING,
            PresentationDomainState.CLOSING_CLEANUP to AnimationRecipe.QUIET,
            PresentationDomainState.COOLDOWN to AnimationRecipe.IDLE,
            PresentationDomainState.ERROR_RECOVERY to AnimationRecipe.ERROR,
        )
        expected.forEach { (state, recipe) -> assertEquals(recipe, resolver.resolve(Mood.HAPPY, state).recipe) }
    }

    @Test
    fun `only a locked known direction changes gaze`() {
        assertEquals(DirectionGaze.LEFT, resolver.resolve(Mood.NEUTRAL, PresentationDomainState.IDLE, LockedDirection.LEFT).gaze)
        assertEquals(DirectionGaze.CENTER, resolver.resolve(Mood.NEUTRAL, PresentationDomainState.IDLE, LockedDirection.CENTER).gaze)
        assertEquals(DirectionGaze.RIGHT, resolver.resolve(Mood.NEUTRAL, PresentationDomainState.IDLE, LockedDirection.RIGHT).gaze)
        assertEquals(DirectionGaze.CENTER, resolver.resolve(Mood.NEUTRAL, PresentationDomainState.IDLE, LockedDirection.UNKNOWN).gaze)
    }

    @Test
    fun `unknown incomplete and malformed profiles fail closed`() {
        val unknownKey = profileJson.replaceFirst("\"version\": 1", "\"version\": 1, \"filename\": \"arbitrary.png\"")
        val missingMood = profileJson.replace(Regex("\\s*\"supportive\"[^\\n]+\\n"), "\n")
        val unknownRecipe = profileJson.replaceFirst("\"idle\"", "\"downloaded_asset.png\"")
        val wrongVersion = profileJson.replaceFirst("\"version\": 1", "\"version\": 2")

        listOf(unknownKey, missingMood, unknownRecipe, wrongVersion, "{}").forEach { invalid ->
            assertThrows(MoodProfileException::class.java) { MoodPresentationResolver.parse(invalid) }
        }
    }

    @Test
    fun `resolver output cannot represent filenames opcodes or servo values`() {
        val fields = PresentationResolution::class.java.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) }
            .map { it.type }
        assertTrue(fields.all { it.isEnum })
        assertTrue(fields.none { it == String::class.java || it == Int::class.java })
    }

    private fun loadProfile(): String {
        val candidates = listOf(
            File("src/main/assets/${StageModule.MOOD_PROFILE_ASSET}"),
            File("feature/stage/src/main/assets/${StageModule.MOOD_PROFILE_ASSET}"),
        )
        return candidates.firstOrNull(File::isFile)?.readText()
            ?: error("mood profile asset not found from ${File(".").absolutePath}")
    }
}
