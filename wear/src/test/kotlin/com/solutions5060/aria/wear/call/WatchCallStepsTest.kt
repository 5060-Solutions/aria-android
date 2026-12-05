package com.solutions5060.aria.wear.call

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallState
import uniffi.aria_mobile.EndReason
import uniffi.aria_mobile.MobileException

class WatchCallStepsTest {
    private class FakeEngine(private val acceptedId: String = "incoming-t1") : WatchCallSteps.CallEngine {
        val calls = mutableListOf<String>()
        var onAccept: () -> Unit = {}

        override fun accept(token: String): String {
            calls += "accept:$token"
            onAccept()
            return acceptedId
        }

        override fun hangup(callId: String) {
            calls += "hangup:$callId"
        }
    }

    @Test
    fun acceptedCallStaysUp() {
        val engine = FakeEngine()
        assertTrue(WatchCallSteps.acceptOrHangUp(engine, "t1") { true })
        assertEquals(listOf("accept:t1"), engine.calls)
    }

    @Test
    fun endTappedDuringTheAcceptHangsUpOnceItReturns() {
        val engine = FakeEngine()
        var ended = false
        // The user taps End while the accept is still in flight (the engine refuses a hangup then).
        engine.onAccept = { ended = true }
        assertFalse(WatchCallSteps.acceptOrHangUp(engine, "t1") { !ended })
        assertEquals(listOf("accept:t1", "hangup:incoming-t1"), engine.calls)
    }

    @Test
    fun aFailedLateHangupIsNotAnError() {
        val engine = object : WatchCallSteps.CallEngine {
            override fun accept(token: String) = "incoming-t1"
            override fun hangup(callId: String) = throw MobileException.InvalidState("gone")
        }
        assertFalse(WatchCallSteps.acceptOrHangUp(engine, "t1") { false })
    }

    @Test
    fun callerGoneBeforeThePushEndsTheRingAsMissed() {
        val event = WatchCallSteps.pushFailure("incoming-t1", MobileException.CallFailed("no call offer"))
        assertEquals(WatchCallEvent.Engine("incoming-t1", CallState.ENDED, EndReason.CALLER_CANCELLED), event)
        // Through the reducer: the ring stops quietly with one missed call and no offer.
        val ringing = WatchCallReducer.reduce(
            null,
            WatchCallEvent.Push(CallPush("t1", "sip:102@pbx", null, "https://gw", null)),
            0L,
        ) { false }.call
        val ended = WatchCallReducer.reduce(ringing, event!!, 0L) { false }
        assertEquals(WatchCallPhase.Ended(WatchEndReason.CALLER_CANCELED), ended.call!!.phase)
        assertEquals(1, ended.effects.count { it is WatchCallEffect.PostMissed })
        assertFalse(ended.effects.any { it is WatchCallEffect.OfferOtherMode })
    }

    @Test
    fun networkTroubleKeepsRinging() {
        assertNull(WatchCallSteps.pushFailure("incoming-t1", MobileException.NetworkException("down")))
        assertNull(WatchCallSteps.pushFailure("incoming-t1", MobileException.Timeout("slow")))
        assertNull(WatchCallSteps.pushFailure("incoming-t1", IOException("reset")))
    }

    @Test
    fun anyOtherPushFailureEndsTheRingWithAReason() {
        assertEquals(
            WatchCallEvent.Failed(WatchEndReason.FAILED),
            WatchCallSteps.pushFailure("incoming-t1", MobileException.GatewayException("500")),
        )
    }

    @Test
    fun aRefusedForegroundStartFailsOnlyACallBeingSetUp() {
        assertTrue(WatchCallSteps.failsWithoutForeground(WatchCallPhase.Dialing))
        assertTrue(WatchCallSteps.failsWithoutForeground(WatchCallPhase.Connecting))
        assertFalse(WatchCallSteps.failsWithoutForeground(WatchCallPhase.Active))
        assertFalse(WatchCallSteps.failsWithoutForeground(WatchCallPhase.Ringing))
    }
}
