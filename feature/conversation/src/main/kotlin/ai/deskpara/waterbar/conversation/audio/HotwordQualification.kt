package ai.deskpara.waterbar.conversation.audio

enum class HotwordCondition { C1_NEAR_QUIET, C2_FAR_QUIET, C3_NEAR_WATER, C4_FAR_WATER, C5_NEAR_CONVERSATION }

enum class NegativeKind { SINGLE_WORD, NEAR_PHRASE, ENVIRONMENT, TTS }

data class PositiveTrial(
    val speaker: Int,
    val condition: HotwordCondition,
    val repetition: Int,
    val distanceMeters: Double,
    val ambientDba: Double,
    val phraseDba: Double,
    val detected: Boolean,
    val feedbackLatencyMs: Long?,
)

data class NegativeTrial(val kind: NegativeKind, val detected: Boolean)

data class HotwordQualificationResult(
    val accepted: Boolean,
    val failures: List<String>,
)

object HotwordQualification {
    fun evaluate(positives: List<PositiveTrial>, negatives: List<NegativeTrial>): HotwordQualificationResult {
        val failures = buildList {
            if (positives.size != 200) add("positive-denominator")
            if (positives.any { it.speaker !in 1..20 || it.repetition !in 1..2 }) add("positive-index")
            positives.forEachIndexed { index, trial ->
                val near = trial.condition in setOf(
                    HotwordCondition.C1_NEAR_QUIET,
                    HotwordCondition.C3_NEAR_WATER,
                    HotwordCondition.C5_NEAR_CONVERSATION,
                )
                val distanceRange = if (near) 0.45..0.55 else 1.90..2.10
                if (trial.distanceMeters !in distanceRange) add("distance-$index")
                val quiet = trial.condition in setOf(HotwordCondition.C1_NEAR_QUIET, HotwordCondition.C2_FAR_QUIET)
                if ((quiet && trial.ambientDba > 40.0) || (!quiet && trial.ambientDba !in 53.0..57.0)) {
                    add("ambient-$index")
                }
                if (trial.phraseDba !in 63.0..67.0) add("phrase-$index")
                if (trial.detected && trial.feedbackLatencyMs !in 0L..499L) add("latency-$index")
                if (!trial.detected && trial.feedbackLatencyMs != null) add("latency-missed-$index")
            }
            val expectedCells = (1..20).flatMap { speaker ->
                HotwordCondition.entries.map { condition -> speaker to condition }
            }.toSet()
            val actualCells = positives.groupBy { it.speaker to it.condition }
            if (actualCells.keys != expectedCells || actualCells.values.any { it.size != 2 }) add("positive-cells")
            if (positives.count(PositiveTrial::detected) < 180) add("positive-aggregate")
            (1..20).forEach { speaker ->
                if (positives.count { it.speaker == speaker && it.detected } < 8) add("speaker-$speaker")
            }
            HotwordCondition.entries.forEach { condition ->
                if (positives.count { it.condition == condition && it.detected } < 32) add("condition-${condition.name}")
            }
            actualCells.forEach { (cell, trials) ->
                if (trials.none(PositiveTrial::detected)) add("cell-${cell.first}-${cell.second.name}")
            }

            val expectedNegativeCounts = mapOf(
                NegativeKind.SINGLE_WORD to 200,
                NegativeKind.NEAR_PHRASE to 300,
                NegativeKind.ENVIRONMENT to 300,
                NegativeKind.TTS to 200,
            )
            expectedNegativeCounts.forEach { (kind, count) ->
                if (negatives.count { it.kind == kind } != count) add("negative-denominator-${kind.name}")
            }
            val detections = negatives.filter(NegativeTrial::detected)
            if (detections.size > 10) add("negative-total")
            if (detections.any { it.kind == NegativeKind.SINGLE_WORD }) add("negative-single")
            if (detections.any { it.kind == NegativeKind.TTS }) add("negative-tts")
            if (detections.count { it.kind == NegativeKind.NEAR_PHRASE } > 3) add("negative-near")
            if (detections.count { it.kind == NegativeKind.ENVIRONMENT } > 7) add("negative-environment")
        }
        return HotwordQualificationResult(failures.isEmpty(), failures)
    }
}
