package ai.deskpara.waterbar.benchmark

import kotlin.math.ceil

object AcceptanceMath {
    fun nearestRankP95(samples: List<Long>): Long {
        require(samples.isNotEmpty())
        val sorted = samples.sorted()
        val index = ceil(0.95 * sorted.size).toInt() - 1
        return sorted[index]
    }

    fun medianPssMiB(samplesKb: List<Long>): Double {
        require(samplesKb.size == 5)
        return samplesKb.sorted()[2] / 1024.0
    }

    fun memoryAccepted(beforeKb: List<Long>, afterKb: List<Long>): Boolean {
        val medianDeltaMiB = medianPssMiB(afterKb) - medianPssMiB(beforeKb)
        val tailStrictlyIncreasing = afterKb.zipWithNext().all { (a, b) -> b > a }
        return medianDeltaMiB <= 10.0 && !tailStrictlyIncreasing
    }
}
