package com.solutions5060.aria.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallDirection

class OngoingCallNotificationTest {

    private fun call(key: String, phase: CallPhase, connectedAt: Long? = null) = CallUiState(
        key = key,
        callId = key,
        remoteUri = "sip:$key@pbx",
        remoteName = null,
        direction = CallDirection.OUTBOUND,
        phase = phase,
        connectedAtElapsed = connectedAt,
    )

    @Test
    fun promotionIsRequestedOnAndroid16AndLaterOnly() {
        assertFalse(OngoingCallNotification.requestsPromotion(35))
        assertTrue(OngoingCallNotification.requestsPromotion(36))
        assertTrue(OngoingCallNotification.requestsPromotion(37))
    }

    @Test
    fun aRingingCallWaitingNeverTakesTheNotificationFromTheCallInProgress() {
        val a = call("a", CallPhase.ACTIVE, connectedAt = 100)
        val b = call("b", CallPhase.INCOMING)
        assertEquals("a", OngoingCallNotification.pick(listOf(b, a))?.key)
        assertNull(OngoingCallNotification.pick(listOf(b)))
    }

    @Test
    fun theTalkingCallBeatsOneOnHoldAndADialingCallIsTheLastResort() {
        val held = call("held", CallPhase.HELD, connectedAt = 50)
        val talking = call("talking", CallPhase.ACTIVE, connectedAt = 200)
        assertEquals("talking", OngoingCallNotification.pick(listOf(held, talking))?.key)
        assertEquals("held", OngoingCallNotification.pick(listOf(held, call("dial", CallPhase.CONNECTING)))?.key)
        assertEquals("dial", OngoingCallNotification.pick(listOf(call("dial", CallPhase.CONNECTING)))?.key)
        assertNull(OngoingCallNotification.pick(listOf(call("gone", CallPhase.ENDED, connectedAt = 1))))
    }
}
