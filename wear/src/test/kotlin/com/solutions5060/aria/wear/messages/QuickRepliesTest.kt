package com.solutions5060.aria.wear.messages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickRepliesTest {
    @Test fun emptyIsRefused() = assertNotNull(QuickReplies.problem("   ", optedOut = false))

    @Test fun optedOutIsRefused() = assertNotNull(QuickReplies.problem("Hi", optedOut = true))

    @Test fun tooLongIsRefused() {
        // 4 GSM-7 segments: 153 septets each once it splits.
        assertNotNull(QuickReplies.problem("a".repeat(153 * 3 + 1), optedOut = false))
    }

    @Test fun threeSegmentsIsStillFine() = assertNull(QuickReplies.problem("a".repeat(153 * 3), optedOut = false))

    @Test fun shortIsFine() = assertNull(QuickReplies.problem("On my way", optedOut = false))

    @Test fun eachProblemHasItsOwnReason() {
        val reasons = setOf(
            QuickReplies.problem("", optedOut = false),
            QuickReplies.problem("a".repeat(1000), optedOut = false),
            QuickReplies.problem("Hi", optedOut = true),
        )
        assertEquals(3, reasons.size)
    }

    @Test fun offersFiveQuickReplies() = assertTrue(QuickReplies.DEFAULTS.size == 5 && QuickReplies.DEFAULTS.toSet().size == 5)
}
