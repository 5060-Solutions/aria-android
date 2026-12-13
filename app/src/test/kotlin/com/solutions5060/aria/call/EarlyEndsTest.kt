package com.solutions5060.aria.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EarlyEndsTest {
    @Test
    fun anEndReportedBeforeTheRingIsKeptForIt() {
        val ends = EarlyEnds()
        ends.put("t1", EndReason.ANSWERED_ELSEWHERE)
        assertEquals(EndReason.ANSWERED_ELSEWHERE, ends.take("t1"))
        // Taken once.
        assertNull(ends.take("t1"))
        assertNull(ends.take("t2"))
    }

    @Test
    fun onlyTheNewestFewAreKept() {
        val ends = EarlyEnds(capacity = 2)
        ends.put("a", EndReason.MISSED)
        ends.put("b", EndReason.MISSED)
        ends.put("c", EndReason.ANSWERED_ELSEWHERE)
        assertNull(ends.take("a"))
        assertEquals(EndReason.MISSED, ends.take("b"))
        assertEquals(EndReason.ANSWERED_ELSEWHERE, ends.take("c"))
    }

    @Test
    fun onlyAnIncomingCallsIdNamesItsToken() {
        assertEquals("tok", EarlyEnds.tokenOf("incoming-tok"))
        assertNull(EarlyEnds.tokenOf("out-1"))
        assertNull(EarlyEnds.tokenOf("incoming-"))
    }
}
