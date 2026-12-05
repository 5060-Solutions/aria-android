package com.solutions5060.aria.wear.glance

import org.junit.Assert.assertEquals
import org.junit.Test

class GlanceTextTest {
    @Test fun nothingIsEmpty() = assertEquals("", GlanceText.short(WatchGlance(0, 0, 0)))

    @Test fun voicemailAndMissedAreSummed() = assertEquals("3", GlanceText.short(WatchGlance(2, 1, 0)))

    @Test fun capsAt99() = assertEquals("99+", GlanceText.short(WatchGlance(150, 0, 0)))

    @Test fun messagesDoNotCount() = assertEquals("", GlanceText.short(WatchGlance(0, 0, 7)))

    @Test fun exactly99IsNotCapped() = assertEquals("99", GlanceText.short(WatchGlance(50, 49, 0)))
}
