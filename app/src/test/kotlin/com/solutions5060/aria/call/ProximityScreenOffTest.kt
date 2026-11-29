package com.solutions5060.aria.call

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProximityScreenOffTest {

    @Test
    fun aConnectedEarpieceCallBlanksTheScreenNearTheEar() {
        assertTrue(ProximityScreenOff.wanted(connected = true, route = AudioRouteType.EARPIECE))
        // No route reported yet is the earpiece, Telecom's default for a call.
        assertTrue(ProximityScreenOff.wanted(connected = true, route = null))
    }

    @Test
    fun speakerHeadsetAndBluetoothKeepTheScreenOn() {
        listOf(AudioRouteType.SPEAKER, AudioRouteType.BLUETOOTH, AudioRouteType.WIRED_HEADSET, AudioRouteType.STREAMING)
            .forEach { assertFalse(it.name, ProximityScreenOff.wanted(connected = true, route = it)) }
    }

    @Test
    fun aCallThatIsNotConnectedKeepsTheScreenOn() {
        assertFalse(ProximityScreenOff.wanted(connected = false, route = AudioRouteType.EARPIECE))
    }

    @Test
    fun anOpenKeypadReleasesTheScreen() {
        assertFalse(ProximityScreenOff.wanted(connected = true, route = AudioRouteType.EARPIECE, keypadOpen = true))
    }
}
