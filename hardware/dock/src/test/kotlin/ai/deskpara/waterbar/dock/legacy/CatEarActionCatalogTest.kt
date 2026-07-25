package ai.deskpara.waterbar.dock.legacy

import ai.deskpara.waterbar.contracts.EarAction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CatEarActionCatalogTest {
    @Test
    fun `every contract action has a valid ordered timeline`() {
        EarAction.entries.forEach { action ->
            val timeline = CatEarActionCatalog.timeline(action)

            assertTrue(timeline.isNotEmpty(), action.name)
            assertEquals(timeline.map(CatEarFrame::offsetMs).sorted(), timeline.map(CatEarFrame::offsetMs), action.name)
            timeline.forEach { frame ->
                assertEquals(4, frame.deltas.size)
                assertTrue(frame.deltas.all { it in -45..45 }, action.name)
            }
        }
    }

    @Test
    fun `fill frames match CatEar linear interpolation`() {
        val expanded = CatEarActionCatalog.expand(
            listOf(
                CatEarFrame(0, listOf(0, -10, 10, 0), fillCount = 3),
                CatEarFrame(400, listOf(40, 10, -10, 20)),
            ),
        )

        assertEquals(listOf(0L, 100L, 200L, 300L, 400L), expanded.map(CatEarFrame::offsetMs))
        assertEquals(listOf(20, 0, 0, 10), expanded[2].deltas)
    }

    @Test
    fun `relative deltas use firmware origin and clamp before protocol encoding`() {
        assertEquals(listOf(135, 35, 156, 146), CatEarActionCatalog.absolutePose(listOf(80, -80, 45, 80)))
        assertEquals(listOf(45, 125, 66, 56), CatEarActionCatalog.absolutePose(listOf(-80, 80, -80, -80)))
    }
}
