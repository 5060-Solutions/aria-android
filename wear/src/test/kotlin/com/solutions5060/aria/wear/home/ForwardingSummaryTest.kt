package com.solutions5060.aria.wear.home

import com.solutions5060.aria.pbx.CallForward
import com.solutions5060.aria.pbx.ForwardType
import org.junit.Assert.assertEquals
import org.junit.Test

class ForwardingSummaryTest {
    private fun forward(type: ForwardType, enabled: Boolean) = CallForward("f-$type", type, "+13035550100", 20, enabled)

    @Test fun doNotDisturbWins() {
        assertEquals(ForwardingSummary.DND, ForwardingSummary.of(true, listOf(forward(ForwardType.UNCONDITIONAL, true))))
    }

    @Test fun anEnabledAlwaysForward() {
        assertEquals(ForwardingSummary.ALWAYS, ForwardingSummary.of(false, listOf(forward(ForwardType.BUSY, true), forward(ForwardType.UNCONDITIONAL, true))))
    }

    @Test fun anotherEnabledForward() {
        assertEquals(ForwardingSummary.ON, ForwardingSummary.of(false, listOf(forward(ForwardType.BUSY, true))))
    }

    @Test fun disabledForwardsAreOff() {
        assertEquals(ForwardingSummary.OFF, ForwardingSummary.of(false, listOf(forward(ForwardType.UNCONDITIONAL, false))))
    }
}
