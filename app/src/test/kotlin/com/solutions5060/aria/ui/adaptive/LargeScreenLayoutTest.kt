package com.solutions5060.aria.ui.adaptive

import androidx.compose.ui.unit.dp
import com.solutions5060.aria.ui.call.keypadHidesAvatar
import com.solutions5060.aria.ui.dialer.centredPadInset
import com.solutions5060.aria.ui.history.historySupporting
import com.solutions5060.aria.ui.voicemail.StackedActionsWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tablet and foldable layout decisions (issue #50), at the emulator sizes they were found on. */
class LargeScreenLayoutTest {

    // Window widths in dp: 7-inch (Nexus 7), 10-inch (Pixel Tablet), Pixel Fold unfolded.
    private val tab7Portrait = 600.dp
    private val tab7Landscape = 960.dp
    private val tab10Portrait = 800.dp
    private val tab10Landscape = 1280.dp
    private val foldUnfolded = 841.dp

    @Test
    fun sevenInchPortraitKeepsOneColumn() {
        // Beside the rail a 250 dp detail pane squeezed Call back / Delete to a letter a line.
        assertFalse(PaneLayout.twoPaneWindow(tab7Portrait))
    }

    @Test
    fun widerWindowsGetBothPanesWithARoomyDetail() {
        for (window in listOf(tab10Portrait, foldUnfolded, tab7Landscape, tab10Landscape)) {
            assertTrue("$window", PaneLayout.twoPaneWindow(window))
            val total = window - PaneLayout.RailWidth
            val detail = total - PaneLayout.listWidth(total)
            assertTrue("$window detail $detail", detail >= PaneLayout.DetailMin)
            assertTrue("$window detail $detail", detail >= StackedActionsWidth)
        }
    }

    @Test
    fun listPaneStaysWithinItsBounds() {
        assertEquals(PaneLayout.ListMin, PaneLayout.listWidth(500.dp))
        assertEquals(PaneLayout.ListMax, PaneLayout.listWidth(2000.dp))
        assertEquals(400.dp, PaneLayout.listWidth(1000.dp))
    }

    @Test
    fun detailShowsTheChosenItemElseTheNewest() {
        val ids = listOf("newest", "older", "oldest")
        assertEquals("older", selectedOrFirst("older", ids))
        assertEquals("newest", selectedOrFirst(null, ids))
        // A chosen item that was deleted falls back to the newest, not to an empty pane.
        assertEquals("newest", selectedOrFirst("gone", ids))
        assertNull(selectedOrFirst(null, emptyList()))
    }

    @Test
    fun narrowHistoryRowsPutTheTimeInTheSupportingLine() {
        // A row in the narrowest list pane: the time column would squeeze the name and wrap "Missed".
        val narrowRow = PaneLayout.ListMin - 32.dp
        assertEquals("Missed · 10:47 AM", historySupporting("Missed", "10:47 AM", narrowRow))
        // A phone row (411 dp window) keeps its trailing time column.
        assertEquals("Missed", historySupporting("Missed", "10:47 AM", 379.dp))
    }

    @Test
    fun openKeypadFoldsTheAvatarAwayOnlyWhenTheColumnIsShort() {
        assertTrue(keypadHidesAvatar(960.dp)) // 7-inch portrait
        assertTrue(keypadHidesAvatar(923.dp)) // Pixel phone
        assertFalse(keypadHidesAvatar(1280.dp)) // 10-inch portrait
    }

    @Test
    fun wideDialerKeysAreCappedAndThePadIsCentred() {
        // 7-inch portrait: the 440 dp column used to give 120 dp keys.
        val tab7 = KeypadMetrics.forSpace(width = 440.dp, height = 760.dp, rowSpacing = 24.dp, maxKey = KeypadMetrics.WideMaxKey)
        assertEquals(KeypadMetrics.WideMaxKey, tab7.key)
        // 10-inch portrait: room to spare, so there is space under the pad as well as above it.
        assertTrue(centredPadInset(1256.dp, tab7) > 200.dp)
        // A short window has nothing to spare.
        val short = KeypadMetrics.forSpace(width = 440.dp, height = 420.dp, rowSpacing = 24.dp, maxKey = KeypadMetrics.WideMaxKey)
        assertEquals(0.dp, centredPadInset(576.dp, short))
    }

    @Test
    fun phoneKeysAreNotAffectedByTheWideCap() {
        val phone = KeypadMetrics.forSpace(width = 363.dp, height = 700.dp, rowSpacing = 24.dp)
        assertTrue("key ${phone.key}", phone.key > KeypadMetrics.WideMaxKey)
    }
}
