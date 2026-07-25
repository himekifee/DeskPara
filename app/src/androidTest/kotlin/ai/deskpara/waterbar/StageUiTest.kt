package ai.deskpara.waterbar

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.WindowManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.platform.app.InstrumentationRegistry
import ai.deskpara.waterbar.contracts.PerceptionResultFactory
import ai.deskpara.waterbar.contracts.TurnResponseFactory
import ai.deskpara.waterbar.conversation.OfflineStoryCatalog
import ai.deskpara.waterbar.domain.DomainModule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain

@OptIn(ExperimentalTestApi::class)
class StageUiTest {
    private val deviceSetup = object : ExternalResource() {
        override fun before() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val packageName = instrumentation.targetContext.packageName
            instrumentation.uiAutomation.executeShellCommand("settings put secure immersive_mode_confirmations confirmed").close()
            listOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CAMERA,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            ).forEach { permission ->
                instrumentation.uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            }
        }
    }
    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(deviceSetup).around(composeRule)

    @Test
    fun releasingAtThreeQuarterSecondDoesNotActivate() {
        composeRule.waitUntilAtLeastOneExists(hasTestTag("activation-target"), timeoutMillis = 5_000)
        composeRule.onNodeWithTag("activation-target").performTouchInput {
            longClick(durationMillis = 750)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("activation-target").assertIsDisplayed()
        check(composeRule.onAllNodesWithTag("stop").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun stageHoldActivationAndStopRemainReachable() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
        composeRule.onNodeWithTag("stage").assertIsDisplayed()
        composeRule.runOnUiThread { assertSecure(false) }
        composeRule.onNodeWithTag("settings").performClick()
        composeRule.waitUntilAtLeastOneExists(hasTestTag("admin"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("OFFLINE").performClick()
        composeRule.onNodeWithText("Done").performScrollTo().performClick()
        composeRule.waitUntilAtLeastOneExists(
            hasTestTag("activation-target"),
            timeoutMillis = 5_000,
        )
        composeRule.onNodeWithTag("activation-target").assertIsDisplayed()
        composeRule.onNodeWithTag("activation-target").performTouchInput {
            longClick(durationMillis = ACTIVATION_HOLD_MILLIS + 100)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stop").assertIsDisplayed()
        composeRule.runOnUiThread { assertSecure(false) }
        composeRule.onNodeWithTag("stop").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntilAtLeastOneExists(
            hasTestTag("activation-target"),
            timeoutMillis = DomainModule.COOLDOWN_DURATION_MS + 5_000,
        )
        composeRule.onNodeWithTag("activation-target").assertIsDisplayed()
        check(composeRule.onAllNodesWithTag("stop").fetchSemanticsNodes().isEmpty())
        composeRule.runOnUiThread { assertSecure(false) }
    }

    @Test
    fun packagedOfflineStoriesValidateOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val assets = context.assets
        val catalog = OfflineStoryCatalog { path -> assets.open(path).bufferedReader().use { it.readText() } }
        listOf("stress-meeting-water", "victory-heart-video", "quiet-no-speech").forEach { id ->
            val story = catalog.load(id)
            story.turns.map(TurnResponseFactory::parse).also { turns ->
                check(turns.last().end) { id }
            }
            story.perceptions.forEach(PerceptionResultFactory::parse)
        }
        val requestedPermissions = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
        ).requestedPermissions.orEmpty()
        check(Manifest.permission.INTERNET in requestedPermissions)
        check(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC == 0)
    }

    @Test
    fun adminOpensWithoutAuthenticationAndCredentialSemanticsContainNoEditableValue() {
        composeRule.onNodeWithTag("settings").performClick()
        composeRule.waitUntilAtLeastOneExists(hasTestTag("admin"), timeoutMillis = 5_000)
        composeRule.runOnUiThread { assertSecure(false) }
        listOf("credential", "tts-credential").forEach { tag ->
            val semantics = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config.toString()
            check("EditableText" !in semantics)
            check("InputText" !in semantics)
        }
    }

    @Test
    fun subtitleInDemoModeIsTopCenteredAndDoesNotOverlapControls() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
        composeRule.onNodeWithTag("settings").performClick()
        composeRule.waitUntilAtLeastOneExists(hasTestTag("admin"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("DEMO").performClick()
        composeRule.onNodeWithText("Done").performScrollTo().performClick()

        composeRule.waitUntilAtLeastOneExists(hasTestTag("activation-target"), timeoutMillis = 5_000)

        composeRule.onNodeWithTag("activation-target").performTouchInput {
            longClick(durationMillis = ACTIVATION_HOLD_MILLIS + 100)
        }

        composeRule.waitUntilAtLeastOneExists(hasTestTag("privacy-casting"), timeoutMillis = 15_000)
        composeRule.waitUntilAtLeastOneExists(hasTestTag("subtitle").and(hasText("Moe moe")), timeoutMillis = 15_000)

        val stageBounds = composeRule.onNodeWithTag("stage").fetchSemanticsNode().boundsInRoot
        val subtitleBounds = composeRule.onNodeWithTag("subtitle").fetchSemanticsNode().boundsInRoot
        val privacyBounds = composeRule.onNodeWithTag("privacy-casting").fetchSemanticsNode().boundsInRoot
        val stopBounds = composeRule.onNodeWithTag("stop").fetchSemanticsNode().boundsInRoot

        check(subtitleBounds.bottom <= stageBounds.bottom / 2) {
            "Subtitle bottom (${subtitleBounds.bottom}) must be in upper half of stage (${stageBounds.bottom / 2})"
        }
        val controlsBottom = maxOf(privacyBounds.bottom, stopBounds.bottom)
        check(subtitleBounds.top >= controlsBottom) {
            "Subtitle top (${subtitleBounds.top}) overlaps controls bottom ($controlsBottom)"
        }

        val stageCenter = stageBounds.left + (stageBounds.width / 2f)
        val subtitleCenter = subtitleBounds.left + (subtitleBounds.width / 2f)
        check(Math.abs(stageCenter - subtitleCenter) <= 1f) {
            "Subtitle not horizontally centered. Stage center: $stageCenter, Subtitle center: $subtitleCenter"
        }
    }

    private fun assertSecure(expected: Boolean) {
        val secure = composeRule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        check(secure == expected) { "FLAG_SECURE expected=$expected actual=$secure" }
    }
}
