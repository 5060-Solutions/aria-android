package com.solutions5060.aria.wear.forwarding

import com.solutions5060.aria.pbx.CallForward
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.wear.recents.RecentCall
import com.solutions5060.aria.wear.recents.RecentDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardingRulesTest {
    private fun forward(destination: String) = CallForward("f1", ForwardType.UNCONDITIONAL, destination, 20, false)

    private fun recent(id: String, dialable: String?) =
        RecentCall(id, null, dialable.orEmpty(), dialable, RecentDirection.IN, false, "2026-12-01T10:00:00Z")

    @Test fun orderIsAlwaysBusyNoAnswer() =
        assertEquals(listOf(ForwardType.UNCONDITIONAL, ForwardType.BUSY, ForwardType.NO_ANSWER), ForwardingRules.ORDER)

    @Test fun enablingWithoutDestinationNeedsOne() = assertTrue(ForwardingRules.needsDestination(null, enabling = true))

    @Test fun enablingExistingDoesNot() = assertFalse(ForwardingRules.needsDestination(forward("+13035550100"), enabling = true))

    @Test fun enablingWithBlankDestinationNeedsOne() = assertTrue(ForwardingRules.needsDestination(forward(" "), enabling = true))

    @Test fun disablingNeverNeedsOne() = assertFalse(ForwardingRules.needsDestination(null, enabling = false))

    @Test fun emergencyDestinationRefused() = assertNotNull(ForwardingRules.destinationError("911") { it == "911" })

    @Test fun ordinaryDestinationAccepted() = assertNull(ForwardingRules.destinationError("+13035550100") { it == "911" })

    @Test fun defaultTimeoutMatchesThePhone() = assertEquals(20, ForwardingRules.DEFAULT_RING_TIMEOUT_SECS)

    @Test
    fun recentDestinationsAreDialableDistinctAndBounded() {
        val calls = listOf(recent("1", "101"), recent("2", null), recent("3", "101"), recent("4", "102"), recent("5", "103"))
        assertEquals(listOf("101", "102"), ForwardingRules.recentDestinations(calls, limit = 2).map { it.dialable })
    }
}
