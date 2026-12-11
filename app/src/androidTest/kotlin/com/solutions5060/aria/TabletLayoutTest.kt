package com.solutions5060.aria

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.solutions5060.aria.ui.adaptive.ReadableMaxWidth
import com.solutions5060.aria.ui.adaptive.readableWidth
import com.solutions5060.aria.ui.settings.CodecsScreen
import com.solutions5060.aria.ui.settings.CodecsTags
import com.solutions5060.aria.ui.setup.ManualSetupScreen
import com.solutions5060.aria.ui.setup.ManualSetupTags
import com.solutions5060.aria.ui.theme.AriaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aria_mobile.AudioCodec

/**
 * Expanded-width layouts (a 10 to 13 inch tablet in landscape): the
 * single-column sub-screens keep a readable width, centered, instead of
 * stretching their rows and fields across the window. Each screen is laid
 * out in a fixed 1200 dp frame, so this runs the same on a phone or a tablet.
 */
@RunWith(AndroidJUnit4::class)
class TabletLayoutTest {

    @get:Rule
    val rule = createComposeRule()

    private val frame = "frame"
    private val expandedWidth = 1200.dp

    private fun frameOf(width: Dp, content: @Composable () -> Unit) {
        rule.setContent {
            AriaTheme {
                Box(Modifier.requiredWidth(width).fillMaxHeight().testTag(frame)) { content() }
            }
        }
        rule.waitForIdle()
    }

    /** Unclipped, so a frame wider than a phone's window still measures true. */
    private fun bounds(tag: String): Rect {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        return Rect(node.positionInRoot, node.size.toSize())
    }

    private fun dp(px: Float): Float = px / rule.density.density

    /** [tag] is nearly [ReadableMaxWidth] wide (less the screen's own padding) and centered in the frame. */
    private fun assertReadableAndCentered(tag: String) {
        val outer = bounds(frame)
        val inner = bounds(tag)
        val width = dp(inner.width)
        assertTrue("$tag is $width dp wide", width <= ReadableMaxWidth.value + 0.5f && width >= ReadableMaxWidth.value - 64f)
        assertEquals("$tag is centered", dp(outer.center.x), dp(inner.center.x), 1f)
    }

    @Test
    fun readableWidthCapsAndCentersOnAWideWindow() {
        frameOf(expandedWidth) {
            Box(Modifier.readableWidth().fillMaxSize().testTag("content"))
        }
        assertEquals(ReadableMaxWidth.value, dp(bounds("content").width), 0.5f)
        assertReadableAndCentered("content")
    }

    @Test
    fun readableWidthLeavesAPhoneWidthAlone() {
        frameOf(411.dp) {
            Box(Modifier.readableWidth().height(10.dp).testTag("content"))
        }
        assertEquals(411f, dp(bounds("content").width), 0.5f)
    }

    @Test
    fun readableWidthCapsALandscapePhone() {
        frameOf(891.dp) {
            Box(Modifier.readableWidth().height(10.dp).testTag("content"))
        }
        assertReadableAndCentered("content")
    }

    @Test
    fun codecRowsKeepAReadableWidth() {
        frameOf(expandedWidth) { CodecsScreen(onBack = {}) }
        assertReadableAndCentered(CodecsTags.row(AudioCodec.OPUS))
    }

    @Test
    fun manualSetupFieldsKeepAReadableWidth() {
        frameOf(expandedWidth) { ManualSetupScreen(onBack = {}, onSignedIn = {}, verify = {}) }
        assertReadableAndCentered(ManualSetupTags.SERVER)
        assertReadableAndCentered(ManualSetupTags.SIGN_IN)
    }
}
