package com.solutions5060.aria

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.solutions5060.aria.ui.security.AppLockGateContent
import com.solutions5060.aria.ui.security.SecurityTags
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A covered screen is not composed at all: nothing under the cover for TalkBack or a data load. */
@RunWith(AndroidJUnit4::class)
class AppLockGateTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun coveredContentIsNeverComposedAndComesBackOnUnlock() {
        var covered by mutableStateOf(true)
        var composed = 0
        rule.setContent {
            AppLockGateContent(covered = covered) {
                composed++
                Text("protected-voicemail")
            }
        }
        rule.onNodeWithTag(SecurityTags.COVER).assertExists()
        rule.onNodeWithText("protected-voicemail").assertDoesNotExist()
        assertEquals(0, composed)

        rule.runOnUiThread { covered = false }
        rule.waitForIdle()
        rule.onNodeWithTag(SecurityTags.COVER).assertDoesNotExist()
        rule.onNodeWithText("protected-voicemail").assertExists()

        rule.runOnUiThread { covered = true }
        rule.waitForIdle()
        rule.onNodeWithText("protected-voicemail").assertDoesNotExist()
    }
}
