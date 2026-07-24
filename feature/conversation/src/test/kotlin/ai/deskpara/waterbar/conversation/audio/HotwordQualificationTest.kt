package ai.deskpara.waterbar.conversation.audio

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HotwordQualificationTest {
    @Test
    fun `exact positive and negative denominators pass frozen gates`() {
        val result = HotwordQualification.evaluate(completePositives(), completeNegatives())

        assertTrue(result.accepted, result.failures.joinToString())
    }

    @Test
    fun `missing cell and tts self wake cannot pass`() {
        val positives = completePositives().dropLast(1)
        val negatives = completeNegatives().toMutableList().also {
            val index = it.indexOfFirst { trial -> trial.kind == NegativeKind.TTS }
            it[index] = it[index].copy(detected = true)
        }

        val result = HotwordQualification.evaluate(positives, negatives)

        assertFalse(result.accepted)
        assertTrue("positive-denominator" in result.failures)
        assertTrue("positive-cells" in result.failures)
        assertTrue("negative-tts" in result.failures)
    }

    private fun completePositives(): List<PositiveTrial> = (1..20).flatMap { speaker ->
        HotwordCondition.entries.flatMap { condition ->
            (1..2).map { repetition ->
                PositiveTrial(
                    speaker = speaker,
                    condition = condition,
                    repetition = repetition,
                    distanceMeters = if (condition.name.contains("NEAR")) 0.50 else 2.00,
                    ambientDba = if (condition.name.contains("QUIET")) 40.0 else 55.0,
                    phraseDba = 65.0,
                    detected = true,
                    feedbackLatencyMs = 100,
                )
            }
        }
    }

    private fun completeNegatives(): List<NegativeTrial> = buildList {
        repeat(200) { add(NegativeTrial(NegativeKind.SINGLE_WORD, detected = false)) }
        repeat(300) { add(NegativeTrial(NegativeKind.NEAR_PHRASE, detected = false)) }
        repeat(300) { add(NegativeTrial(NegativeKind.ENVIRONMENT, detected = false)) }
        repeat(200) { add(NegativeTrial(NegativeKind.TTS, detected = false)) }
    }
}
