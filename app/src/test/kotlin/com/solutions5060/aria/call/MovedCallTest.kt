package com.solutions5060.aria.call

import com.solutions5060.aria.history.CallHistoryRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallDirection
import uniffi.aria_mobile.EndReason as CoreEndReason

/** "Moved to …" ends, the pull's "Moving call here…", and "Reconnecting…". */
class MovedCallTest {

    private fun call(phase: CallPhase, direction: CallDirection = CallDirection.OUTBOUND) = CallUiState(
        key = "k",
        callId = "outgoing-1",
        remoteUri = "sip:+13035550100@pbx",
        remoteName = "Dana",
        direction = direction,
        phase = phase,
    )

    @Test
    fun theCoresMovedEndIsAMoveNotAHangup() {
        assertEquals(EndReason.MOVED, CallStateMapping.endReasonFor(CoreEndReason.MOVED))
        assertEquals(
            EndReason.MOVED,
            CallStateMapping.endReasonForEngineEnd(false, true, CallDirection.INBOUND, CoreEndReason.MOVED),
        )
        // Not a dropped call either.
        assertFalse(CallStateMapping.isConnectionLoss(CoreEndReason.MOVED, wasAnswered = true, localHangupRequested = false))
    }

    @Test
    fun aMovedEndNamesTheDeviceWhenKnown() {
        val ended = call(CallPhase.ENDED).copy(moved = true, movedTo = "Desk phone")
        assertEquals(EndedLine.MovedTo("Desk phone"), CallStateMapping.endedLine(ended))
    }

    @Test
    fun aMovedEndWithNoDeviceSaysAnotherDeviceNeverCallEnded() {
        val ended = call(CallPhase.ENDED).copy(moved = true)
        assertEquals(EndedLine.MovedElsewhere, CallStateMapping.endedLine(ended))
    }

    @Test
    fun anOlderGatewaysHangupWithAConfirmedMoveStillReadsAsMoved() {
        // The PBX's BYE arrived as a plain hangup; the call_moved event named the device.
        val ended = call(CallPhase.ENDED).copy(movedTo = "Aria for Mac")
        assertEquals(EndedLine.MovedTo("Aria for Mac"), CallStateMapping.endedLine(ended))
        assertEquals(EndReason.MOVED, CallStateMapping.historyReason(EndReason.REMOTE_HANGUP, "Aria for Mac"))
        assertEquals(EndReason.REMOTE_HANGUP, CallStateMapping.historyReason(EndReason.REMOTE_HANGUP, null))
        assertEquals(EndReason.LOCAL_HANGUP, CallStateMapping.historyReason(EndReason.LOCAL_HANGUP, "Aria for Mac"))
    }

    @Test
    fun aNoMediaEndSaysTheCallStayedOnTheOldDeviceNeverCallEnded() {
        assertEquals(EndReason.NO_MEDIA, CallStateMapping.endReasonFor(CoreEndReason.NO_MEDIA))
        assertEquals(
            EndReason.NO_MEDIA,
            CallStateMapping.endReasonForEngineEnd(false, true, CallDirection.OUTBOUND, CoreEndReason.NO_MEDIA),
        )
        assertFalse(CallStateMapping.isConnectionLoss(CoreEndReason.NO_MEDIA, wasAnswered = true, localHangupRequested = false))
        val stayed = call(CallPhase.ENDED).copy(stayedElsewhere = true, movingFrom = "Desk phone")
        assertEquals(EndedLine.StayedOn("Desk phone"), CallStateMapping.endedLine(stayed))
        assertEquals(EndedLine.StayedOn(null), CallStateMapping.endedLine(stayed.copy(movingFrom = null)))
        assertEquals(EndedLine.StayedOn(null), CallStateMapping.endedLine(stayed.copy(movingFrom = " ")))
        assertNotEquals(EndedLine.Ended, CallStateMapping.endedLine(stayed))
    }

    @Test
    fun otherEndsAreUnchanged() {
        assertEquals(EndedLine.Ended, CallStateMapping.endedLine(call(CallPhase.ENDED)))
        assertEquals(EndedLine.HeldForYou, CallStateMapping.endedLine(call(CallPhase.ENDED).copy(heldForYou = true)))
    }

    @Test
    fun aMovedCallIsKeptInHistoryAsTransferred() {
        val entry = CallHistoryRecorder.entryFor("sip:+13035550100@pbx", "Dana", CallDirection.INBOUND, 0, 42, EndReason.MOVED)!!
        assertTrue(entry.transferred)
        assertFalse(entry.missed)
    }

    @Test
    fun aPullReadsMovingCallHereUntilItConnects() {
        val pulling = call(CallPhase.CONNECTING).copy(pulling = true)
        assertTrue(CallStateMapping.showsMovingHere(pulling))
        assertTrue(CallStateMapping.showsMovingHere(pulling.copy(phase = CallPhase.RINGING)))
        assertFalse(CallStateMapping.showsMovingHere(pulling.copy(phase = CallPhase.ACTIVE)))
        assertFalse(CallStateMapping.showsMovingHere(call(CallPhase.CONNECTING)))
    }

    @Test
    fun aPullPlaysNoRingbackOfTheAppsOwn() {
        // The core plays the connecting tick and the handoff chirp: the app adds nothing.
        val pulling = call(CallPhase.RINGING).copy(pulling = true)
        assertFalse(RingbackPolicy.shouldPlay(listOf(pulling)))
        assertTrue("an ordinary outgoing call still rings back", RingbackPolicy.shouldPlay(listOf(call(CallPhase.RINGING))))
    }

    @Test
    fun aMovedEndPlaysNothingOfTheAppsOwn() {
        // The core played the handoff chirp before Ended; the app neither repeats nor cuts it.
        val ended = call(CallPhase.ENDED).copy(moved = true)
        assertFalse(RingbackPolicy.shouldPlay(listOf(ended)))
    }

    @Test
    fun reconnectingShowsOnALiveCallOnly() {
        val active = call(CallPhase.ACTIVE).copy(reconnecting = true)
        assertTrue(CallStateMapping.showsReconnecting(active))
        assertTrue(CallStateMapping.showsReconnecting(active.copy(phase = CallPhase.HELD)))
        assertFalse(CallStateMapping.showsReconnecting(active.copy(phase = CallPhase.ENDED)))
        assertFalse(CallStateMapping.showsReconnecting(call(CallPhase.ACTIVE)))
    }
}
