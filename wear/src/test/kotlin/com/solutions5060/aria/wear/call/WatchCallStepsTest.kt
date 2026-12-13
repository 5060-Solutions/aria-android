package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.PendingMove
import com.solutions5060.aria.watch.WatchCallTake
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallState
import uniffi.aria_mobile.CancelReason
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
    fun aCallThatEndedBeforeItsOfferIsLeftToTheCoresEnded() {
        // The core reports Ended with the reason (answered elsewhere, or the caller gave up): no plain missed call here.
        assertNull(
            WatchCallSteps.pushFailure(
                "incoming-t1",
                MobileException.CallFailed("Call failed: the call ended before its offer was fetched"),
            ),
        )
        val ringing = WatchCallReducer.reduce(
            null,
            WatchCallEvent.Push(CallPush("t1", "sip:102@pbx", null, "https://gw", null)),
            0L,
        ) { false }.call
        val ended = WatchCallReducer.reduce(
            ringing,
            WatchCallEvent.Engine("incoming-t1", CallState.ENDED, EndReason.ANSWERED_ELSEWHERE, CancelReason.ANSWERED_ELSEWHERE),
            0L,
        ) { false }
        assertEquals(WatchCallPhase.Ended(WatchEndReason.ANSWERED_ELSEWHERE), ended.call!!.phase)
        assertFalse(ended.effects.any { it is WatchCallEffect.PostMissed })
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
    fun theWatchsOwnMoveIsNeverLeftSilentlyRinging() {
        // No ring and no Answer to try again: a move the engine was not told about ends, with a reason.
        assertEquals(
            WatchCallEvent.Failed(WatchEndReason.NO_NETWORK),
            WatchCallSteps.pushFailure("incoming-t1", MobileException.NetworkException("down"), accepting = true),
        )
        assertEquals(
            WatchCallEvent.Failed(WatchEndReason.NO_NETWORK),
            WatchCallSteps.pushFailure("incoming-t1", IOException("reset"), accepting = true),
        )
        assertEquals(
            WatchCallEvent.Engine("incoming-t1", CallState.ENDED, EndReason.CALLER_CANCELLED),
            WatchCallSteps.pushFailure("incoming-t1", MobileException.CallFailed("no call offer"), accepting = true),
        )
        assertEquals(
            WatchCallEvent.Failed(WatchEndReason.FAILED),
            WatchCallSteps.pushFailure("incoming-t1", MobileException.GatewayException("500"), accepting = true),
        )
    }

    private val take = WatchCallTake(null, "+13035550142", "Alex", null, "Pixel 9 Pro")

    @Test
    fun aMovePushForTheCallBeingPulledWaitsForThePullsRequest() {
        // The PBX can send its INVITE before the move request's answer reaches the watch.
        assertTrue(WatchCallSteps.waitsForPull("m-1", "sip:+13035550142@pbx", pending = null, pulling = take))
        assertTrue(WatchCallSteps.waitsForPull("m-1", "sip:3035550142@pbx", PendingMove("m-0", "c0", null, 0L), take))
    }

    @Test
    fun anyOtherPushDoesNotWaitForThePull() {
        // Not a move, or no pull under way: decided at once.
        assertFalse(WatchCallSteps.waitsForPull(null, "sip:+13035550142@pbx", null, take))
        assertFalse(WatchCallSteps.waitsForPull("m-1", "sip:+13035550142@pbx", null, null))
        // Another caller's move (a desk phone's): rings at once, labeled.
        assertFalse(WatchCallSteps.waitsForPull("m-1", "sip:+13035550199@pbx", null, take))
        // The request already came back: the pending move decides.
        assertFalse(WatchCallSteps.waitsForPull("M-1", "sip:+13035550142@pbx", PendingMove("m-1", "c1", null, 0L), take))
    }

    @Test
    fun aRefusedForegroundStartFailsOnlyACallBeingSetUp() {
        assertTrue(WatchCallSteps.failsWithoutForeground(WatchCallPhase.Dialing))
        assertTrue(WatchCallSteps.failsWithoutForeground(WatchCallPhase.Connecting))
        assertFalse(WatchCallSteps.failsWithoutForeground(WatchCallPhase.Active))
        assertFalse(WatchCallSteps.failsWithoutForeground(WatchCallPhase.Ringing))
    }
}
