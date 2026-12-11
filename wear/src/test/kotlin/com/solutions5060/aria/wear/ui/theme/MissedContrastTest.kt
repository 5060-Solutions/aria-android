package com.solutions5060.aria.wear.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test

class MissedContrastTest {
    private val rowSurface = Color(0xFF1B211D)

    @Test fun missedTitleMeetsContrastOnTheRow() {
        assertTrue(Contrast.ratio(AriaWearColors.MissedText, rowSurface) >= 4.5)
    }

    @Test fun failedTextMeetsContrastOnBlackAndOnTheRow() {
        val error = Color(0xFFFFB4AB)
        assertTrue(Contrast.ratio(error, Color.Black) >= 4.5)
        assertTrue(Contrast.ratio(error, rowSurface) >= 4.5)
    }
}
