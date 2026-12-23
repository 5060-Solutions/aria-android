package com.solutions5060.aria.wear.call

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import org.junit.Rule

/** A cold-boot Wear device can open the charging UI over a call during a test. */
abstract class WatchCallScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    protected fun showCall(content: @Composable () -> Unit) {
        rule.activityRule.scenario.onActivity {
            it.setShowWhenLocked(true)
            it.setTurnScreenOn(true)
            it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        rule.setContent(content)
        foreground()
    }

    protected fun foreground() {
        val scenario = rule.activityRule.scenario
        if (scenario.state != Lifecycle.State.RESUMED) scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
    }
}
