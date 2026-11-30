package dev.local.vizioremote.ui

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.local.vizioremote.MainActivity
import org.junit.Rule
import org.junit.Test

/** Debug source-set factory ensures these launch flags cannot enable a release fake. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class RemoteFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private fun launch(error: Boolean = false): ActivityScenario<MainActivity> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return ActivityScenario.launch(Intent(context, MainActivity::class.java)
            .putExtra("dev.local.vizioremote.FAKE_TV", true)
            .putExtra("dev.local.vizioremote.FAKE_ERROR", error))
    }
    private fun screenshot(name: String) {
        compose.waitUntil(5000) { compose.onAllNodesWithText("Working…").fetchSemanticsNodes().isEmpty() }
        compose.waitForIdle()
        Thread.sleep(400) // Let the compositor present the settled frame before capture.
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        java.io.FileOutputStream(java.io.File(dir, "$name.png")).use { instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun click(text: String) { compose.onNodeWithText(text).performScrollTo().performClick() }
    private fun awaitText(text: String) { compose.waitUntil(5000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() } }
    private fun setupToPin() {
        compose.waitUntil(5000) { compose.onAllNodesWithText("Working…").fetchSemanticsNodes().isEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText("TV address").performTextInput("tv.local")
        click("Connect"); awaitText("Trust this TV?")
        compose.onNodeWithText("Trust this TV?").assertIsDisplayed()
        click("Trust and pair"); awaitText("Enter the TV PIN")
    }
    private fun pair() {
        setupToPin()
        compose.onNodeWithText("TV PIN").performTextInput("0123")
        click("Pair TV"); awaitText("TV controls")
    }
    @Test fun setupTrustPinRotationRemoteAndForget() {
        launch().use { scenario ->
            screenshot("setup-picker")
            setupToPin()
            screenshot("pin")
            compose.onNodeWithText("TV PIN").performTextInput("01")
            scenario.recreate()
            compose.onNodeWithText("Enter the TV PIN").assertExists()
            compose.onNodeWithText("TV PIN").assertTextContains("••")
            compose.onNodeWithText("TV PIN").performTextInputSelection(androidx.compose.ui.text.TextRange(2))
            compose.onNodeWithText("TV PIN").performTextInput("23")
            click("Pair TV"); awaitText("TV controls")
            screenshot("remote-portrait")
            for (key in listOf("Up", "Down", "Left", "Right", "OK", "Menu", "Back", "Volume up", "Volume down")) {
                if (key in listOf("Up", "Down", "Left", "Right", "Volume up", "Volume down")) compose.onNodeWithContentDescription(key).performScrollTo().performClick() else click(key)
                compose.waitUntil(5000) { compose.onAllNodesWithText("Working…").fetchSemanticsNodes().isEmpty() }
            }
            scenario.recreate(); compose.onNodeWithText("TV controls").assertExists()
            scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            Thread.sleep(800); compose.waitForIdle(); screenshot("remote-landscape")
            scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            Thread.sleep(800); compose.waitForIdle()
            click("Forget TV / Re-pair"); awaitText("Connect your TV")
        }
    }
    @Test fun incorrectPinAndCommandErrorAreRecoverable() {
        launch(error = true).use {
            setupToPin()
            compose.onNodeWithText("TV PIN").performTextInput("9999")
            click("Pair TV"); awaitText("Incorrect PIN. Try again. Debug TV PIN: 0123.")
            compose.onNodeWithText("TV PIN").performTextInput("0123")
            click("Pair TV"); awaitText("TV controls")
            compose.onNodeWithContentDescription("Up").performScrollTo().performClick(); awaitText("TV timed out. Check your network and try again."); screenshot("remote-error")
            compose.onNodeWithContentDescription("Up").assertIsEnabled()
        }
    }
    @Test fun rapidPressesKeepControlsEnabledWithoutSpinner() {
        launch().use {
            pair()
            val up = compose.onNodeWithContentDescription("Up")
            up.performScrollTo().performClick()
            up.assertIsEnabled()
            compose.onAllNodesWithText("Working…").assertCountEquals(0)
            compose.onNodeWithContentDescription("Right").performClick().assertIsEnabled()
            compose.onNodeWithText("OK").performClick().assertIsEnabled()
            compose.onAllNodesWithText("Working…").assertCountEquals(0)
            screenshot("remote-arrows")
        }
    }
    @Test fun cancelTrustReturnsToSetup() {
        launch().use {
            compose.onNodeWithText("TV address").performTextInput("tv.local")
            click("Connect"); awaitText("Trust this TV?"); click("Cancel")
            awaitText("Connect your TV")
        }
    }
    @Test fun discoveredTvPickerStillRequiresTrust() {
        launch().use {
            awaitText("Living Room TV")
            click("Living Room TV")
            compose.onNodeWithText("TV address").assertTextContains("192.168.1.20")
            click("Connect"); awaitText("Trust this TV?")
            compose.onNodeWithText("Trust and pair").assertExists()
        }
    }
}
