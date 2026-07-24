package ai.deskpara.waterbar.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith

@LargeTest
@RunWith(AndroidJUnit4::class)
class WaterBarMacrobenchmark {
    @get:Rule val benchmark = MacrobenchmarkRule()
    private val targetPackage = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    @Test
    fun acceptanceMathUsesFrozenNearestRankAndMemoryRules() {
        assertEquals(95L, AcceptanceMath.nearestRankP95((1L..100L).toList()))
        assertEquals(100.0, AcceptanceMath.medianPssMiB(listOf(102_400, 100_352, 101_376, 99_328, 103_424)), 0.0)
        assertTrue(
            AcceptanceMath.memoryAccepted(
                beforeKb = listOf(100_000, 100_000, 100_000, 100_000, 100_000),
                afterKb = listOf(109_000, 109_000, 109_000, 109_000, 109_000),
            ),
        )
        assertFalse(
            AcceptanceMath.memoryAccepted(
                beforeKb = List(5) { 100_000 },
                afterKb = listOf(100_001, 100_002, 100_003, 100_004, 100_005),
            ),
        )
    }

    @Test
    fun coldStartupAndFirstFrame() {
        benchmark.measureRepeated(
            packageName = targetPackage,
            metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            startupMode = StartupMode.COLD,
            iterations = 3,
            setupBlock = { pressHome() },
            measureBlock = { startActivityAndWait() },
        )
    }
}
