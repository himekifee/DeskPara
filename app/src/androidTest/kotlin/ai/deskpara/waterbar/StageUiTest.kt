package ai.deskpara.waterbar

import android.view.WindowManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain

@OptIn(ExperimentalTestApi::class)
class StageUiTest {
    private val deviceSetup = object : ExternalResource() {
        override fun before() {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand("settings put secure immersive_mode_confirmations confirmed")
                .close()
        }
    }
    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(deviceSetup).around(composeRule)

    @Test
    fun stageStartQuietAndStopRemainReachable() {
        composeRule.onNodeWithTag("stage").assertIsDisplayed()
        composeRule.runOnUiThread { assertSecure(false) }
        composeRule.onNodeWithTag("screen-start").assertIsDisplayed()
        composeRule.onNodeWithTag("screen-start").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stop").assertIsDisplayed()
        composeRule.runOnUiThread { assertSecure(true) }
        composeRule.onNodeWithTag("quiet-toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stop").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntilAtLeastOneExists(hasTestTag("screen-start"), timeoutMillis = 5_000)
        composeRule.onNodeWithTag("screen-start").assertIsDisplayed()
        check(composeRule.onAllNodesWithTag("stop").fetchSemanticsNodes().isEmpty())
        composeRule.runOnUiThread { assertSecure(false) }
    }

    private fun assertSecure(expected: Boolean) {
        val secure = composeRule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        check(secure == expected) { "FLAG_SECURE expected=$expected actual=$secure" }
    }
}
