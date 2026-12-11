package com.solutions5060.aria.ui

import com.solutions5060.aria.service.ConnectionState
import com.solutions5060.aria.service.ConnectionStatus
import com.solutions5060.aria.ui.call.CallQuality
import com.solutions5060.aria.ui.call.codecDisplayName
import com.solutions5060.aria.ui.components.RegistrationStatus
import com.solutions5060.aria.ui.connection.nodeHost
import com.solutions5060.aria.ui.connection.toRegistrationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uniffi.aria_mobile.CallQuality as CoreQuality

class CallQualityTest {

    @Test
    fun theCoresRatingMapsToTheBars() {
        assertEquals(CallQuality.Unknown, CallQuality.of(null))
        assertEquals(0, CallQuality.Unknown.bars)
        assertEquals(CallQuality.Good, CallQuality.of(CallStatsFixtures.stats(quality = CoreQuality.GOOD)))
        assertEquals(CallQuality.Fair, CallQuality.of(CallStatsFixtures.stats(quality = CoreQuality.FAIR)))
        assertEquals(CallQuality.Poor, CallQuality.of(CallStatsFixtures.stats(quality = CoreQuality.POOR)))
        assertEquals(CallQuality.Unknown, CallQuality.of(CallStatsFixtures.stats(quality = CoreQuality.UNKNOWN)))
    }

    @Test
    fun recoveringConnectingReadsReconnecting() {
        assertEquals(
            RegistrationStatus.Reconnecting,
            ConnectionState(status = ConnectionStatus.CONNECTING, recovering = true).toRegistrationStatus(),
        )
        assertEquals(RegistrationStatus.Connecting, ConnectionState(status = ConnectionStatus.CONNECTING).toRegistrationStatus())
        assertEquals(
            RegistrationStatus.Registered,
            ConnectionState(status = ConnectionStatus.REGISTERED, recovering = true).toRegistrationStatus(),
        )
    }

    @Test
    fun gatewayNodeShowsTheHostOnly() {
        assertEquals("gw2.ariaroute.com", nodeHost("gw2.ariaroute.com:443"))
        assertEquals("10.0.0.7", nodeHost("10.0.0.7:8443"))
        assertEquals("[2001:db8::1]", nodeHost("[2001:db8::1]:443"))
        assertEquals("gw1", nodeHost("gw1"))
        assertNull(nodeHost(" "))
        assertNull(nodeHost(null))
    }

    @Test
    fun codecNames() {
        assertEquals("Opus", codecDisplayName("opus"))
        assertEquals("G.711 µ-law", codecDisplayName("PCMU"))
        assertEquals("G.711 A-law", codecDisplayName("PCMA"))
        assertEquals("X-Foo", codecDisplayName("X-Foo"))
    }
}
