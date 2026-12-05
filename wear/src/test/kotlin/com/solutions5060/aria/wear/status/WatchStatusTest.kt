package com.solutions5060.aria.wear.status

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchStatusTest {
    @Test fun unpaired() = assertEquals(WatchLineStatus.UNPAIRED, WatchStatus.of(false, false, null, true))

    @Test fun needsPairingWins() =
        assertEquals(WatchLineStatus.NEEDS_PAIRING, WatchStatus.of(true, true, "g", true))

    @Test fun offline() = assertEquals(WatchLineStatus.NO_NETWORK, WatchStatus.of(true, false, "g", false))

    @Test fun notRegistered() = assertEquals(WatchLineStatus.NOT_REGISTERED, WatchStatus.of(true, false, null, true))

    @Test fun ready() = assertEquals(WatchLineStatus.READY, WatchStatus.of(true, false, "g", true))
}
