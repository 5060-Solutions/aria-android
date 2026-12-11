package com.solutions5060.aria.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallDirection

class RingbackTest {

    private fun call(key: String, phase: CallPhase, direction: CallDirection = CallDirection.OUTBOUND) = CallUiState(
        key = key,
        callId = "id-$key",
        remoteUri = "sip:$key@example.com",
        remoteName = null,
        direction = direction,
        phase = phase,
        onHold = phase == CallPhase.HELD,
        connectedAtElapsed = if (phase == CallPhase.ACTIVE || phase == CallPhase.HELD) 1_000L else null,
    )

    /** Records what the controller asked of the tone. */
    private class FakeOutput(var startSucceeds: Boolean = true) : RingbackOutput {
        val events = mutableListOf<String>()
        var playing = false

        override fun start(pattern: RingbackPattern): Boolean {
            events += "start:$pattern"
            playing = startSucceeds
            return startSucceeds
        }

        override fun stop() {
            events += "stop"
            playing = false
        }
    }

    /** A clock the test moves by hand; runs what falls due. */
    private class FakeScheduler : RingbackScheduler {
        var now = 0L
        private val tasks = mutableListOf<Pair<Long, () -> Unit>>()

        override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
            val task = (now + delayMs) to action
            tasks += task
            return { tasks.remove(task) }
        }

        fun advance(ms: Long) {
            now += ms
            while (true) {
                val due = tasks.filter { it.first <= now }.minByOrNull { it.first } ?: break
                tasks.remove(due)
                due.second()
            }
        }

        val pending get() = tasks.size
    }

    private val na = { RingbackPattern.NORTH_AMERICA }
    private val out = FakeOutput()
    private val clock = FakeScheduler()
    private val controller = RingbackController(out, clock)
    private val delay = RingbackController.START_DELAY_MS

    /** Publishes one outgoing call phase (null or ENDED: no live call), as CallManager does. */
    private fun publish(phase: CallPhase?) {
        val live = if (phase == null || phase == CallPhase.ENDED) emptyList() else listOf(call("a", phase))
        controller.update(RingbackPolicy.shouldPlay(live), na)
    }

    /** Publishes each phase, then lets the start delay pass. */
    private fun drive(vararg phases: CallPhase?) {
        for (phase in phases) {
            publish(phase)
            clock.advance(delay)
        }
    }

    // ── Policy ──────────────────────────────────────────────────────────

    @Test
    fun playsOnlyForAnOutgoingCallThatIsRinging() {
        assertTrue(RingbackPolicy.shouldPlay(listOf(call("a", CallPhase.RINGING))))
        assertFalse(RingbackPolicy.shouldPlay(listOf(call("a", CallPhase.CONNECTING))))
        assertFalse(RingbackPolicy.shouldPlay(listOf(call("a", CallPhase.ACTIVE))))
        assertFalse(RingbackPolicy.shouldPlay(listOf(call("a", CallPhase.ENDED))))
        assertFalse(RingbackPolicy.shouldPlay(emptyList()))
    }

    @Test
    fun anIncomingCallNeverGetsRingback() {
        assertFalse(RingbackPolicy.shouldPlay(listOf(call("a", CallPhase.INCOMING, CallDirection.INBOUND))))
        assertFalse(RingbackPolicy.shouldPlay(listOf(call("a", CallPhase.RINGING, CallDirection.INBOUND))))
    }

    @Test
    fun playsForASecondCallRingingWhileTheFirstIsHeld() {
        assertTrue(
            RingbackPolicy.shouldPlay(
                listOf(call("a", CallPhase.HELD, CallDirection.INBOUND), call("b", CallPhase.RINGING)),
            ),
        )
    }

    @Test
    fun patternFollowsTheCountry() {
        assertEquals(RingbackPattern.NORTH_AMERICA, RingbackPolicy.patternFor("us"))
        assertEquals(RingbackPattern.NORTH_AMERICA, RingbackPolicy.patternFor("CA"))
        assertEquals(RingbackPattern.NORTH_AMERICA, RingbackPolicy.patternFor("pr"))
        assertEquals(RingbackPattern.INTERNATIONAL, RingbackPolicy.patternFor("de"))
        assertEquals(RingbackPattern.INTERNATIONAL, RingbackPolicy.patternFor("FR"))
        assertEquals(RingbackPattern.INTERNATIONAL, RingbackPolicy.patternFor("mx"))
    }

    @Test
    fun unknownCountryFallsBackToNorthAmerica() {
        assertEquals(RingbackPattern.NORTH_AMERICA, RingbackPolicy.patternFor(null))
        assertEquals(RingbackPattern.NORTH_AMERICA, RingbackPolicy.patternFor(" "))
    }

    // ── Controller ──────────────────────────────────────────────────────

    @Test
    fun startsOnlyAfterTheDelayOnceRinging() {
        publish(CallPhase.RINGING)
        clock.advance(delay - 1)
        assertFalse(out.playing)
        assertTrue(out.events.isEmpty())
        clock.advance(1)
        assertTrue(out.playing)
        assertTrue(controller.playing)
        assertEquals(listOf("start:NORTH_AMERICA"), out.events)
    }

    @Test
    fun aCallThatFailsAtOnceNeverRings() {
        // The core reports Ringing at dial time; busy, 404 or unreachable
        // come back well inside the delay.
        publish(CallPhase.RINGING)
        clock.advance(300)
        publish(CallPhase.ENDED)
        clock.advance(10 * delay)
        assertTrue(out.events.isEmpty())
        assertFalse(controller.playing)
        assertEquals(0, clock.pending)
    }

    @Test
    fun aCallAnsweredInsideTheDelayNeverRings() {
        publish(CallPhase.RINGING)
        clock.advance(delay / 2)
        publish(CallPhase.ACTIVE)
        clock.advance(10 * delay)
        assertTrue(out.events.isEmpty())
    }

    @Test
    fun startsOnRingingAndStopsOnAnswerAtOnce() {
        drive(CallPhase.CONNECTING, CallPhase.RINGING)
        assertTrue(out.playing)
        publish(CallPhase.ACTIVE)
        // No delay on the way out.
        assertFalse(out.playing)
        assertFalse(controller.playing)
        assertEquals(listOf("start:NORTH_AMERICA", "stop"), out.events)
    }

    @Test
    fun stopsAtOnceWhenTheCallEndsOrIsHungUpWhileRinging() {
        drive(CallPhase.RINGING)
        publish(CallPhase.ENDED)
        assertFalse(out.playing)
        assertEquals(listOf("start:NORTH_AMERICA", "stop"), out.events)
    }

    @Test
    fun repeatedRingingUpdatesDoNotRestartTheToneOrTheDelay() {
        // Route changes and other updates republish the same ringing state.
        publish(CallPhase.RINGING)
        clock.advance(delay - 100)
        publish(CallPhase.RINGING)
        clock.advance(100)
        assertTrue(out.playing)
        drive(CallPhase.RINGING, CallPhase.RINGING)
        assertEquals(listOf("start:NORTH_AMERICA"), out.events)
    }

    @Test
    fun neverPlaysForACallThatFailsBeforeRinging() {
        drive(CallPhase.CONNECTING, CallPhase.ENDED)
        assertTrue(out.events.isEmpty())
    }

    @Test
    fun aToneThatFailsToStartIsNotRetriedOnEveryUpdate() {
        out.startSucceeds = false
        drive(CallPhase.RINGING, CallPhase.RINGING)
        assertFalse(controller.playing)
        assertEquals(listOf("start:NORTH_AMERICA"), out.events)
        // Nothing to stop when it never started.
        drive(CallPhase.ACTIVE)
        assertEquals(listOf("start:NORTH_AMERICA"), out.events)
    }

    @Test
    fun aNewRingingCallStartsTheToneAgain() {
        drive(CallPhase.RINGING, CallPhase.ENDED, CallPhase.CONNECTING, CallPhase.RINGING)
        assertTrue(out.playing)
        assertEquals(listOf("start:NORTH_AMERICA", "stop", "start:NORTH_AMERICA"), out.events)
    }

    @Test
    fun aRedialInsideTheDelayWaitsItsOwnDelay() {
        publish(CallPhase.RINGING)
        clock.advance(delay - 100)
        publish(CallPhase.ENDED)
        publish(CallPhase.RINGING)
        clock.advance(100)
        assertTrue("the first dial's start was canceled", out.events.isEmpty())
        clock.advance(delay - 100)
        assertEquals(listOf("start:NORTH_AMERICA"), out.events)
    }

    @Test
    fun patternIsReadOnlyWhenTheToneStarts() {
        var lookups = 0
        repeat(3) {
            controller.update(true) {
                lookups++
                RingbackPattern.INTERNATIONAL
            }
        }
        assertEquals(0, lookups)
        clock.advance(delay)
        assertEquals(1, lookups)
        assertEquals(listOf("start:INTERNATIONAL"), out.events)
    }
}
