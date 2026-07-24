package ai.deskpara.waterbar

import ai.deskpara.waterbar.stage.AnimationRecipe
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StageControllerTest {
    @Test
    fun `screen start is visible active and stop clears all content`() {
        val controller = StageController()
        controller.startFromScreen()
        assertTrue(controller.uiState.value.active)
        assertTrue(controller.uiState.value.sensitive)
        assertEquals(PrivacyIndicator.ORIENTING, controller.uiState.value.indicator)
        controller.stop()
        val idle = controller.uiState.value
        assertFalse(idle.active)
        assertFalse(idle.sensitive)
        assertEquals(AnimationRecipe.IDLE, idle.recipe)
        assertNull(idle.subtitle)
        assertNull(idle.waterName)
    }

    @Test
    fun `admin cannot open over capture and credential is destroyed on every exit`() {
        val controller = StageController()
        controller.startFromScreen()
        controller.openAdmin()
        assertFalse(controller.uiState.value.adminVisible)
        controller.stop()
        controller.openAdmin()
        controller.updateAdmin { it.copy(credential = "sentinel-secret") }
        assertTrue(controller.uiState.value.sensitive)
        controller.closeAdmin()
        assertEquals("", controller.uiState.value.admin.credential)
        assertFalse(controller.uiState.value.sensitive)

        controller.openAdmin()
        controller.updateAdmin { it.copy(credential = "second-sentinel") }
        controller.onBackgrounded()
        assertEquals("", controller.uiState.value.admin.credential)
        assertFalse(controller.uiState.value.adminVisible)
    }

    @Test
    fun `reset requires a separate confirmation`() {
        val controller = StageController()
        controller.openAdmin()
        controller.updateAdmin { it.copy(modelId = "changed") }
        controller.requestReset()
        assertEquals("changed", controller.uiState.value.admin.modelId)
        assertTrue(controller.uiState.value.admin.resetConfirmation)
        controller.cancelReset()
        assertEquals("changed", controller.uiState.value.admin.modelId)
        controller.requestReset()
        controller.confirmReset()
        assertEquals("qwen3.5-omni-flash", controller.uiState.value.admin.modelId)
    }

    @Test
    fun `quiet mode is immediate and stable across stop`() {
        val controller = StageController()
        controller.startFromScreen()
        controller.setQuiet(true)
        assertEquals(AnimationRecipe.QUIET, controller.uiState.value.recipe)
        controller.setQuiet(false)
        assertEquals(AnimationRecipe.ORIENTING, controller.uiState.value.recipe)
        controller.setQuiet(true)
        controller.stop()
        assertTrue(controller.uiState.value.quietMode)
        assertEquals(AnimationRecipe.IDLE, controller.uiState.value.recipe)
        assertEquals(2_000, ADMIN_HOLD_MILLIS)
    }
}
