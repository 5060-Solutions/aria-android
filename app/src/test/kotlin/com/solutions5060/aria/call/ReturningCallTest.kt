package com.solutions5060.aria.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallDirection
import uniffi.aria_mobile.CancelReason
import uniffi.aria_mobile.EndReason as CoreEndReason

class ReturningCallTest {
    @Test
    fun thePushSaysWhetherTheCallIsComingBack() {
        assertTrue(ReturningCall.fromPush(mapOf("callToken" to "t", "returning" to "move")))
        assertTrue("any value counts", ReturningCall.fromPush(mapOf("callToken" to "t", "returning" to "park")))
        assertFalse(ReturningCall.fromPush(mapOf("callToken" to "t", "returning" to " ")))
        assertFalse(ReturningCall.fromPush(mapOf("callToken" to "t")))
    }

    @Test
    fun anotherLabelKeepsTheRing() {
        assertTrue(ReturningCall.applies(marked = true, holdReturnId = null, originateTo = null, movingFrom = null))
        assertFalse(ReturningCall.applies(marked = false, holdReturnId = null, originateTo = null, movingFrom = null))
        assertFalse(ReturningCall.applies(marked = true, holdReturnId = "hw-1", originateTo = null, movingFrom = null))
        assertFalse(ReturningCall.applies(marked = true, holdReturnId = null, originateTo = "+15550001111", movingFrom = null))
        assertFalse(ReturningCall.applies(marked = true, holdReturnId = null, originateTo = null, movingFrom = "Desk phone"))
    }

    @Test
    fun aCallComingBackNeverPlaysRingback() {
        val ringing = CallUiState(
            key = "k", callId = "incoming-t", remoteUri = "sip:+15550001111@pbx", remoteName = "Ann Lee",
            direction = uniffi.aria_mobile.CallDirection.INBOUND, phase = CallPhase.INCOMING, returning = true,
        )
        assertFalse(RingbackPolicy.shouldPlay(listOf(ringing)))
        assertFalse(RingbackPolicy.shouldPlay(listOf(ringing.copy(phase = CallPhase.CONNECTING))))
    }

    @Test
    fun roundsOfACallComingBackAreFiledOncePerPartyInTenMinutes() {
        val gate = ReturningCall.MissedGate(ReturningCall.MISSED_WINDOW_MS)
        assertTrue(gate.claim("911", nowMillis = 0))
        assertFalse("the next round", gate.claim("911", nowMillis = 30_000))
        assertFalse("still the same call", gate.claim("911", nowMillis = 590_000))
        assertTrue("another party", gate.claim("+13035550100", nowMillis = 30_000))
        assertTrue("after the window", gate.claim("911", nowMillis = 600_000))
        gate.release("911")
        assertTrue("answered, so the next return is a new miss", gate.claim("911", nowMillis = 630_000))
    }

    @Test
    fun aCancelAnsweredElsewhereIsNeverMissed() {
        val inbound = CallDirection.INBOUND
        assertEquals(
            EndReason.ANSWERED_ELSEWHERE,
            CallStateMapping.endReasonForEngineEnd(
                false, false, inbound, CoreEndReason.CALLER_CANCELLED, CancelReason.ANSWERED_ELSEWHERE,
            ),
        )
        assertEquals(
            "a round that ended is still a missed ring",
            EndReason.MISSED,
            CallStateMapping.endReasonForEngineEnd(false, false, inbound, CoreEndReason.CALLER_CANCELLED, CancelReason.ROUND_ENDED),
        )
        assertEquals(
            "no reason: the caller gave up",
            EndReason.MISSED,
            CallStateMapping.endReasonForEngineEnd(false, false, inbound, CoreEndReason.CALLER_CANCELLED, null),
        )
        assertEquals(
            "an answered call is never changed by it",
            EndReason.REMOTE_HANGUP,
            CallStateMapping.endReasonForEngineEnd(false, true, inbound, CoreEndReason.REMOTE_HANGUP, CancelReason.ANSWERED_ELSEWHERE),
        )
    }
}
