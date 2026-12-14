package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallState

class WatchPushGateTest {
    private fun push(token: String) = CallPush(token, "sip:+13035550100@pbx.example.com", "Alex", "https://push.example.com", null)

    /** What the manager does with a push: through the gate, then the reducer. */
    private fun deliver(gate: WatchPushGate, current: WatchCall?, push: CallPush): WatchCallUpdate? =
        if (gate.admit(push)) WatchCallReducer.reduce(current, WatchCallEvent.Push(push, MoveDecision.Ring), 1_000L) { false } else null

    private fun missed(update: WatchCallUpdate?) = update?.effects.orEmpty().count { it is WatchCallEffect.PostMissed }

    @Test
    fun aRepeatedPushForACallTurnedAwayBusyPostsNoSecondMissedNotice() {
        val gate = WatchPushGate()
        val ringing = deliver(gate, null, push("t1"))!!.call!!
        val active = WatchCallReducer.reduce(
            WatchCallReducer.reduce(ringing, WatchCallEvent.Answer, 1_000L) { false }.call,
            WatchCallEvent.Engine(ringing.callId!!, CallState.CONNECTED, null),
            1_000L,
        ) { false }.call
        val busy = deliver(gate, active, push("t2"))
        assertEquals(1, missed(busy))
        // FCM delivers t2 again: nothing, not a second busy reject or "Missed call".
        assertEquals(null, deliver(gate, active, push("t2")))
    }

    @Test
    fun aLateRepeatAfterTheCallWasReplacedDoesNotRingAgain() {
        val gate = WatchPushGate()
        val first = deliver(gate, null, push("t1"))!!.call!!
        val second = deliver(gate, null, push("t2"))!!.call!!
        assertTrue(second.isLive)
        // t1's ring is long gone and the watch now holds t2's: a late t1 push is ignored.
        assertEquals(null, deliver(gate, second, push("t1")))
        assertFalse(first.callToken == second.callToken)
    }

    @Test
    fun aNewCallAlwaysGetsThrough() {
        val gate = WatchPushGate()
        assertTrue(gate.admit(push("a")))
        assertTrue(gate.admit(push("b")))
        assertFalse(gate.admit(push("a")))
    }
}
