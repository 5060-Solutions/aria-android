package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.wear.status.WatchLineStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CallRouterTest {
    private val r1 = MoveDevice("r1", "Pixel", null, null, true, canPlaceCalls = true)
    private val devices = listOf(r1)
    private val isEmergency: (String) -> Boolean = WatchEmergency::isEmergency
    private var savedCheck: (String) -> Boolean = { false }

    @Before
    fun setUp() {
        savedCheck = WatchEmergency.coreCheck
        // No native core in JVM tests: the fallback set decides.
        WatchEmergency.coreCheck = { throw UnsatisfiedLinkError() }
    }

    @After
    fun tearDown() {
        WatchEmergency.coreCheck = savedCheck
    }

    private fun options(dest: String = "102", watch: WatchLineStatus = WatchLineStatus.READY) =
        TalkOnOptions.build(dest, watch, devices, "own")

    @Test
    fun tapShowsPicker() {
        val route = CallRouter.pick("102", options(), isEmergency)
        assertTrue(route is CallRoute.Choose)
        assertEquals(null, (route as CallRoute.Choose).note)
    }

    @Test
    fun tapOnEmergencyIsEmergency() {
        assertEquals(CallRoute.Emergency("911"), CallRouter.pick("911", options("911"), isEmergency))
    }

    @Test
    fun emergencyBeatsRememberedDevice() {
        for (d in listOf("911", "tel:911", "sip:112@pbx", " 9-1-1 ")) {
            assertEquals(
                CallRoute.Emergency(d),
                CallRouter.quick(d, TalkOn.Device("r1", "Pixel"), options(d), devices, isEmergency),
            )
        }
    }

    @Test
    fun quickUsesRememberedWatch() {
        assertEquals(CallRoute.OnWatch("102"), CallRouter.quick("102", TalkOn.Watch, options(), devices, isEmergency))
    }

    @Test
    fun quickUsesRememberedDevice() {
        assertEquals(
            CallRoute.OnDevice("102", r1),
            CallRouter.quick("102", TalkOn.Device("r1", "Pixel"), options(), devices, isEmergency),
        )
    }

    @Test
    fun staleRememberedDeviceShowsPicker() {
        val route = CallRouter.quick("102", TalkOn.Device("r9", "Gone"), options(), devices, isEmergency)
        assertEquals(TalkOnReason.DEVICE_UNAVAILABLE, (route as CallRoute.Choose).note)
    }

    @Test
    fun rememberedWatchUnavailableShowsPicker() {
        val route = CallRouter.quick("102", TalkOn.Watch, options(watch = WatchLineStatus.NOT_REGISTERED), devices, isEmergency)
        assertEquals(TalkOnReason.NOT_REGISTERED, (route as CallRoute.Choose).note)
    }

    @Test
    fun noMemoryShowsPicker() {
        val route = CallRouter.quick("102", null, options(), devices, isEmergency)
        assertEquals(null, (route as CallRoute.Choose).note)
    }

    @Test
    fun rememberedDeviceForFeatureCodeShowsPicker() {
        val route = CallRouter.quick("*97", TalkOn.Device("r1", "Pixel"), options("*97"), devices, isEmergency)
        assertEquals(TalkOnReason.NOT_A_NUMBER, (route as CallRoute.Choose).note)
    }

    @Test
    fun chosenDeviceForFeatureCodeIsRefused() {
        val route = CallRouter.chosen("*97", TalkOn.Device("r1", "Pixel"), devices, isEmergency)
        assertEquals(TalkOnReason.NOT_A_NUMBER, (route as CallRoute.Choose).note)
    }

    @Test
    fun chosenWatchDialsAnything() {
        assertEquals(CallRoute.OnWatch("*97"), CallRouter.chosen("*97", TalkOn.Watch, devices, isEmergency))
    }

    @Test
    fun chosenEmergencyNeverReachesADevice() {
        assertEquals(CallRoute.Emergency("112"), CallRouter.chosen("112", TalkOn.Device("r1", "Pixel"), devices, isEmergency))
    }
}
