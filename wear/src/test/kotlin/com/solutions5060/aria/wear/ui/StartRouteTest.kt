package com.solutions5060.aria.wear.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import com.solutions5060.aria.wear.status.WatchLineStatus
import org.junit.Test

class StartRouteTest {
    @Test fun knownNamesMapToRoutes() {
        assertEquals(Routes.VOICEMAIL, StartRoute.routeOf("voicemail"))
        assertEquals(Routes.RECENTS, StartRoute.routeOf("recents"))
        assertEquals(Routes.MESSAGES, StartRoute.routeOf("messages"))
        assertEquals(Routes.KEYPAD, StartRoute.routeOf("keypad"))
    }

    @Test fun anythingElseIsIgnored() {
        assertNull(StartRoute.routeOf(null))
        assertNull(StartRoute.routeOf(""))
        assertNull(StartRoute.routeOf("forwarding"))
        assertNull(StartRoute.routeOf("emergency/911"))
        assertNull(StartRoute.routeOf("Voicemail"))
    }

    @Test fun setUpOnThePhoneUntilTheWatchHasAnAccount() {
        assertEquals(Routes.PAIR_FROM_PHONE, StartRoute.forStatus(WatchLineStatus.UNPAIRED))
        assertEquals(Routes.PAIR_FROM_PHONE, StartRoute.forStatus(WatchLineStatus.NEEDS_PAIRING))
    }

    @Test fun homeOnceTheWatchHasAnAccount() {
        assertEquals(Routes.HOME, StartRoute.forStatus(WatchLineStatus.READY))
        // Paired but not reachable yet: Home says why instead of asking to set up again.
        assertEquals(Routes.HOME, StartRoute.forStatus(WatchLineStatus.NOT_REGISTERED))
        assertEquals(Routes.HOME, StartRoute.forStatus(WatchLineStatus.NO_NETWORK))
    }
}
