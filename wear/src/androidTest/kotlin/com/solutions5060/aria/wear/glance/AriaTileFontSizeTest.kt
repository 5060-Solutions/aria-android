package com.solutions5060.aria.wear.glance

import androidx.test.platform.app.InstrumentationRegistry
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.status.WatchLineStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wear app quality WO-V14 for the tile: every text in it is 12 sp or larger (the counts' names were
 * 10 sp, the reason for the Play review rejection of 2026-12-14), and every image it shows is one the
 * tile's resources provide.
 */
class AriaTileFontSizeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun device(fontScale: Float) = DeviceParametersBuilders.DeviceParameters.Builder()
        .setScreenWidthDp(192)
        .setScreenHeightDp(192)
        .setScreenDensity(2f)
        .setFontScale(fontScale)
        .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
        .build()

    private val glance = WatchGlance(unreadVoicemail = 1, missedCalls = 2, unreadMessages = 3)

    @Test
    fun everyTextIsAtLeast12Sp() {
        for (scale in listOf(1f, 1.24f)) {
            for (status in WatchLineStatus.entries) {
                val texts = texts(AriaTileLayout.build(context, device(scale), glance, status))
                assertTrue("no text at $scale, $status", texts.isNotEmpty())
                for ((text, sizes) in texts) {
                    assertTrue("\"$text\" has no size", sizes.isNotEmpty())
                    sizes.forEach { assertTrue("\"$text\" is $it sp at $scale, $status", it >= 12f) }
                }
            }
        }
    }

    @Test
    fun theCountsAreNamedByIconsTheResourcesProvide() {
        val layout = AriaTileLayout.build(context, device(1.24f), glance, WatchLineStatus.READY)
        val images = images(layout)
        assertEquals(AriaTileLayout.COUNT_ICONS.keys, images.toSet())
        val provided = AriaTileLayout.resources("v").idToImageMapping.keys
        assertTrue("missing: ${images - provided}", provided.containsAll(images))
        // The names are spoken, not shown.
        val shown = texts(layout).map { it.first }
        listOf(R.string.wear_tile_voicemail, R.string.wear_tile_missed, R.string.wear_tile_messages).map(context::getString).forEach { assertTrue("\"$it\" is shown", it !in shown) }
    }

    private fun children(element: LayoutElement): List<LayoutElement> = when (element) {
        is LayoutElementBuilders.Box -> element.contents
        is LayoutElementBuilders.Column -> element.contents
        is LayoutElementBuilders.Row -> element.contents
        else -> emptyList()
    }

    private fun texts(element: LayoutElement): List<Pair<String, List<Float>>> {
        val own = if (element is LayoutElementBuilders.Text) {
            val style = element.fontStyle
            val sizes = style?.sizes?.map { it.value }?.ifEmpty { null } ?: listOfNotNull(style?.size?.value)
            listOf(element.text?.value.orEmpty() to sizes)
        } else {
            emptyList()
        }
        return own + children(element).flatMap(::texts)
    }

    private fun images(element: LayoutElement): List<String> {
        val own = if (element is LayoutElementBuilders.Image) listOfNotNull(element.resourceId?.value) else emptyList()
        return own + children(element).flatMap(::images)
    }
}
