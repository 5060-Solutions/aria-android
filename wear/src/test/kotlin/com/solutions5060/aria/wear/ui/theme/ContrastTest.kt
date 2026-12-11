package com.solutions5060.aria.wear.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastTest {
    private val black = Color(0xFF000000)
    private val surface = Color(0xFF1B211D)
    private val surfaceHigh = Color(0xFF252B27)
    private val onSurface = Color(0xFFE8EDE8)
    private val onSurfaceVariant = Color(0xFFC8D2C9)
    private val primary = Color(0xFF7DDCB0)
    private val onPrimary = Color(0xFF003826)

    private fun assertText(fg: Color, bg: Color) {
        val r = Contrast.ratio(fg, bg)
        assertTrue("text contrast $r below 4.5", r >= 4.5)
    }

    @Test
    fun ratioMatchesWcagReferences() {
        assertEquals(21.0, Contrast.ratio(Color.White, Color.Black), 0.01)
        assertEquals(1.0, Contrast.ratio(Color.White, Color.White), 0.001)
    }

    @Test
    fun textOnBlack() {
        assertText(onSurface, black)
        assertText(onSurfaceVariant, black)
        assertText(primary, black)
    }

    @Test
    fun textOnSurfaces() {
        assertText(onSurface, surface)
        assertText(onSurfaceVariant, surface)
        assertText(onSurface, surfaceHigh)
        assertText(onSurfaceVariant, surfaceHigh)
    }

    @Test
    fun onPrimaryOnPrimary() {
        assertText(onPrimary, primary)
    }

    // White on call red is about 3.9:1: too low for text, fine for icon glyphs (WCAG
    // non-text contrast, 3:1). Buttons on CallRed therefore carry icons only, never text.
    @Test
    fun whiteIconOnCallRed() {
        val r = Contrast.ratio(AriaWearColors.OnCallRed, AriaWearColors.CallRed)
        assertTrue("icon contrast $r below 3.0", r >= 3.0)
    }

    @Test
    fun themeTokens() {
        assertEquals(Color(0xFFE5484D), AriaWearColors.CallRed)
        assertEquals(Color.White, AriaWearColors.OnCallRed)
    }
}
