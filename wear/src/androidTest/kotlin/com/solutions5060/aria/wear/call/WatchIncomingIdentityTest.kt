package com.solutions5060.aria.wear.call

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.theme.WearTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WatchIncomingIdentityTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun ring(name: String): WatchCall {
        val push = CallPush("example", "sip:1002@office.example;transport=tls", name, "https://push.example", null)
        return WatchCallReducer.reduce(null, WatchCallEvent.Push(push), 100L) { false }.call!!
    }

    @Test fun theWatchRingAndItsNotificationAgreeForNamesNumbersAndPrivateCalls() {
        rule.activityRule.scenario.onActivity {
            it.setShowWhenLocked(true)
            it.setTurnScreenOn(true)
            it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val caller = mutableStateOf(ring("1002@office.example"))
        rule.setContent { WearTheme { IncomingCallScreen(caller.value, onAnswer = {}, onDecline = {}) } }

        checkCaller(caller.value, "1002")
        capture("number")

        rule.runOnIdle { caller.value = ring("Alex <sip:1002@office.example>") }
        checkCaller(caller.value, "Alex")
        rule.onNodeWithText("1002").assertIsDisplayed()
        capture("name")

        rule.runOnIdle { caller.value = ring("Private") }
        checkCaller(caller.value, context.getString(R.string.wear_unknown_caller))
        assertAbsent("1002")
        capture("private")
    }

    // A cold-boot Wear emulator may open the charger UI between two screenshots.
    private fun foreground() {
        val scenario = rule.activityRule.scenario
        if (scenario.state != Lifecycle.State.RESUMED) scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
    }

    private fun checkCaller(call: WatchCall, title: String) {
        foreground()
        assertEquals(title, IncomingCallNotification.title(context, call))
        rule.onNodeWithTag(CALLER_NAME_TAG).assertIsDisplayed().assertTextEquals(title)
        for (value in listOf("office.example", "sip:", "transport=tls")) assertAbsent(value)
    }

    private fun assertAbsent(value: String) {
        val match = hasText(value, substring = true) or hasContentDescription(value, substring = true)
        rule.onNode(match, useUnmergedTree = true).assertDoesNotExist()
    }

    private fun capture(label: String) {
        val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        val output = File(dir, "wear-incoming-$label.png")
        output.parentFile?.mkdirs()
        foreground()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        output.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
