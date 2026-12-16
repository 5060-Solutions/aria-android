package com.solutions5060.aria.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallDirection
import uniffi.aria_mobile.CallState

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
    private val out = FakeOutput()
    private val controller = RingbackController(out)

    /** Publishes one outgoing call phase (null or ENDED: no live call), as CallManager does. */
    private fun publish(phase: CallPhase?) {
        val live = if (phase == null || phase == CallPhase.ENDED) emptyList() else listOf(call("a", phase))
        controller.update(RingbackPolicy.shouldPlay(live), na)
    }

    private fun drive(vararg phases: CallPhase?) {
        for (phase in phases) {
            publish(phase)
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
    fun ringsImmediatelyAndStopsBeforeRemoteAudio() {
        publish(CallStateMapping.phaseFor(CallState.DIALING, CallDirection.OUTBOUND))
        assertFalse(out.playing)
        publish(CallStateMapping.phaseFor(CallState.RINGING, CallDirection.OUTBOUND))
        assertTrue(out.playing)
        publish(CallStateMapping.phaseFor(CallState.EARLY_MEDIA, CallDirection.OUTBOUND))
        assertFalse(out.playing)
        assertEquals(listOf("start:NORTH_AMERICA", "stop"), out.events)
    }

    @Test
    fun remoteAudioWithoutRingingNeverGetsATone() {
        drive(CallPhase.CONNECTING, CallPhase.EARLY_MEDIA, CallPhase.ACTIVE)
        assertTrue(out.events.isEmpty())
        val ringing = call("ringing", CallPhase.RINGING)
        assertFalse(RingbackPolicy.shouldPlay(listOf(ringing, call("early", CallPhase.EARLY_MEDIA))))
        assertFalse(RingbackPolicy.shouldPlay(listOf(ringing, call("active", CallPhase.ACTIVE))))
    }

    @Test
    fun answerWithoutProvisionalResponseStaysSilent() {
        drive(CallPhase.CONNECTING, CallPhase.ACTIVE)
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
    fun repeatedRingingUpdatesDoNotRestartTheTone() {
        // Route changes and other updates republish the same ringing state.
        publish(CallPhase.RINGING)
        publish(CallPhase.RINGING)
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
    fun retryIsSilentUntilAnotherRingingResponse() {
        drive(CallPhase.RINGING, CallPhase.CONNECTING, CallPhase.EARLY_MEDIA)
        assertEquals(listOf("start:NORTH_AMERICA", "stop"), out.events)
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
        assertEquals(1, lookups)
        assertEquals(listOf("start:INTERNATIONAL"), out.events)
    }
}
