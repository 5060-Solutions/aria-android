package com.solutions5060.aria.call

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
