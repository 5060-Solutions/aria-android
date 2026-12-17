package com.solutions5060.aria

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.solutions5060.aria.ui.settings.PhotoActions
import com.solutions5060.aria.ui.theme.AriaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoActionsTest {
    @get:Rule val compose = createComposeRule()
    private var removals = 0
    private var picks = 0

    private fun row(hasPhoto: Boolean, busy: Boolean = false) {
        compose.setContent {
            AriaTheme {
                PhotoActions(hasPhoto, busy, onChoose = { picks++ }, onRemove = { removals++ })
            }
        }
    }

    private fun text(@StringRes id: Int) =
        compose.onNodeWithText(InstrumentationRegistry.getInstrumentation().targetContext.getString(id))

    @Test
    fun photoPickerIsOnlyOfferedInsideTheEditor() {
        row(false)
        text(R.string.directory_photo_choose).assertDoesNotExist()
        text(R.string.directory_your_photo).performClick()
        text(R.string.directory_photo_remove).assertDoesNotExist()
        assertEquals(0, picks)
        text(R.string.directory_photo_choose).performClick()
        assertEquals(1, picks)
    }

    @Test
    fun removalCanBeCancelledAndRequiresConfirmation() {
        row(true)
        text(R.string.directory_photo_remove).assertDoesNotExist()
        repeat(2) { attempt ->
            text(R.string.directory_your_photo).performClick()
            text(R.string.directory_photo_change).assertIsDisplayed()
            text(R.string.directory_photo_remove).performClick()
            text(R.string.settings_remove_photo_title).assertIsDisplayed()
            assertEquals(0, removals)
            text(if (attempt == 0) R.string.action_cancel else R.string.directory_photo_remove).performClick()
            compose.waitForIdle()
            assertEquals(attempt, removals)
        }
        assertEquals(0, picks)
    }

    @Test
    fun busyStateCannotStartASecondEdit() {
        row(true, busy = true)
        text(R.string.directory_your_photo).assertHasNoClickAction()
    }
}
