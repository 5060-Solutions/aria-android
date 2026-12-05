package com.solutions5060.aria.wear.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
