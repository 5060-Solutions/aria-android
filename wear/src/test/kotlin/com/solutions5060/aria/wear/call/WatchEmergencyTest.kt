package com.solutions5060.aria.wear.call

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WatchEmergencyTest {
    private var saved: (String) -> Boolean = { false }

    @Before fun setUp() { saved = WatchEmergency.coreCheck }

    @After fun tearDown() { WatchEmergency.coreCheck = saved }

    @Test
    fun usesCore() {
        WatchEmergency.coreCheck = { it == "999" }
        assertTrue(WatchEmergency.isEmergency("999"))
        assertFalse(WatchEmergency.isEmergency("911"))
    }

    @Test
    fun failsClosedWithoutCore() {
        WatchEmergency.coreCheck = { throw UnsatisfiedLinkError() }
        assertTrue(WatchEmergency.isEmergency("911"))
        assertTrue(WatchEmergency.isEmergency("tel:112"))
        assertTrue(WatchEmergency.isEmergency("sip:000@pbx;user=phone"))
        assertFalse(WatchEmergency.isEmergency("102"))
    }

    @Test
    fun dialNumberDropsSchemeAndFormatting() {
        assertTrue(WatchEmergency.dialNumber("tel:9-1-1") == "911")
        assertTrue(WatchEmergency.dialNumber("sip:112@pbx") == "112")
    }
}
