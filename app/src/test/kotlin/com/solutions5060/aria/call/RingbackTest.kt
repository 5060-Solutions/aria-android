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

    private val na = { RingbackPattern.NORTH_AMERICA }

    /** Drives the controller through outgoing call phases, as CallManager publishes them. */
    private fun RingbackController.drive(vararg phases: CallPhase?) {
        for (phase in phases) {
            val live = if (phase == null || phase == CallPhase.ENDED) emptyList() else listOf(call("a", phase))
            update(RingbackPolicy.shouldPlay(live), na)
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
    fun startsOnRingingAndStopsOnAnswer() {
        val out = FakeOutput()
        val controller = RingbackController(out)
        controller.drive(CallPhase.CONNECTING, CallPhase.RINGING)
        assertTrue(out.playing)
        assertTrue(controller.playing)
        controller.drive(CallPhase.ACTIVE)
        assertFalse(out.playing)
        assertFalse(controller.playing)
        assertEquals(listOf("start:NORTH_AMERICA", "stop"), out.events)
    }

    @Test
    fun stopsWhenTheCallEndsOrIsHungUpWhileRinging() {
        val out = FakeOutput()
        val controller = RingbackController(out)
        controller.drive(CallPhase.RINGING, CallPhase.ENDED)
        assertFalse(out.playing)
        assertEquals(listOf("start:NORTH_AMERICA", "stop"), out.events)
    }

    @Test
    fun repeatedRingingUpdatesDoNotRestartTheTone() {
        val out = FakeOutput()
        val controller = RingbackController(out)
        // Route changes and other updates republish the same ringing state.
        controller.drive(CallPhase.RINGING, CallPhase.RINGING, CallPhase.RINGING)
        assertEquals(listOf("start:NORTH_AMERICA"), out.events)
    }

    @Test
    fun neverPlaysForACallThatFailsBeforeRinging() {
        val out = FakeOutput()
        val controller = RingbackController(out)
        controller.drive(CallPhase.CONNECTING, CallPhase.ENDED)
        assertTrue(out.events.isEmpty())
    }

    @Test
    fun aToneThatFailsToStartIsNotRetriedOnEveryUpdate() {
        val out = FakeOutput(startSucceeds = false)
        val controller = RingbackController(out)
        controller.drive(CallPhase.RINGING, CallPhase.RINGING)
        assertFalse(controller.playing)
        assertEquals(listOf("start:NORTH_AMERICA"), out.events)
        // Nothing to stop when it never started.
        controller.drive(CallPhase.ACTIVE)
        assertEquals(listOf("start:NORTH_AMERICA"), out.events)
    }

    @Test
    fun aNewRingingCallStartsTheToneAgain() {
        val out = FakeOutput()
        val controller = RingbackController(out)
        controller.drive(CallPhase.RINGING, CallPhase.ENDED, CallPhase.CONNECTING, CallPhase.RINGING)
        assertTrue(out.playing)
        assertEquals(listOf("start:NORTH_AMERICA", "stop", "start:NORTH_AMERICA"), out.events)
    }

    @Test
    fun stopSilencesAToneThatIsPlaying() {
        val out = FakeOutput()
        val controller = RingbackController(out)
        controller.drive(CallPhase.RINGING)
        controller.stop()
        assertFalse(out.playing)
        assertFalse(controller.wanted)
        controller.stop()
        assertEquals(listOf("start:NORTH_AMERICA", "stop"), out.events)
    }

    @Test
    fun patternIsReadOnlyWhenTheToneStarts() {
        val out = FakeOutput()
        val controller = RingbackController(out)
        var lookups = 0
        repeat(3) {
            controller.update(true) {
                lookups++
                RingbackPattern.INTERNATIONAL
            }
        }
        assertEquals(1, lookups)
        assertEquals(listOf("start:INTERNATIONAL"), out.events)
    }
}
