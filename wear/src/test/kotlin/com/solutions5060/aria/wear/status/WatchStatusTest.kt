package com.solutions5060.aria.wear.status

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchStatusTest {
    @Test fun unpaired() = assertEquals(WatchLineStatus.UNPAIRED, WatchStatus.of(false, false, null, true))

    @Test fun needsPairingWins() =
        assertEquals(WatchLineStatus.NEEDS_PAIRING, WatchStatus.of(true, true, "g", true))

    @Test fun offline() = assertEquals(WatchLineStatus.NO_NETWORK, WatchStatus.of(true, false, "g", false))

    @Test fun notRegistered() = assertEquals(WatchLineStatus.NOT_REGISTERED, WatchStatus.of(true, false, null, true))

    @Test fun pairedWatchCanDialWhileIncomingCallsArePending() {
        val waiting = WatchStatus.of(true, false, "g", true, incomingReady = false)
        assertEquals(WatchLineStatus.WAITING_FOR_PUSH, waiting)
        assertEquals(true, waiting.canDial)
        assertEquals(false, WatchStatus.needsSetup(waiting))
        assertEquals(WatchLineStatus.NEEDS_PAIRING, WatchStatus.of(true, true, "g", true, incomingReady = false))
        assertEquals(WatchLineStatus.NO_NETWORK, WatchStatus.of(true, false, "g", false, incomingReady = false))
        assertEquals(WatchLineStatus.NOT_REGISTERED, WatchStatus.of(true, false, "", true, incomingReady = false))
    }

    @Test fun ready() = assertEquals(WatchLineStatus.READY, WatchStatus.of(true, false, "g", true))
}
