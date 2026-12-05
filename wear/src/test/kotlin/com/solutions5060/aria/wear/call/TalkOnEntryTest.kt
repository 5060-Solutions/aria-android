package com.solutions5060.aria.wear.call

import com.solutions5060.aria.wear.status.WatchLineStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class TalkOnEntryTest {
    private val emergency: (String) -> Boolean = { it.filter(Char::isDigit) in setOf("911", "112") }
    private val device = TalkOn.Device("r1", "Pixel")

    @Test
    fun tappedEmergencyGoesAtOnceEvenWithTheWatchDownAndNothingLoaded() {
        for (watch in listOf(null, WatchLineStatus.NO_NETWORK, WatchLineStatus.UNPAIRED)) {
            assertEquals(
                TalkOnStart.Go(CallRoute.Emergency("911")),
                TalkOnEntry.start("911", quick = false, last = null, watch = watch, isEmergency = emergency),
            )
        }
    }

    @Test
    fun longPressedEmergencyBeatsARememberedDeviceBeforeTheListLoads() {
        assertEquals(
            TalkOnStart.Go(CallRoute.Emergency("tel:112")),
            TalkOnEntry.start("tel:112", quick = true, last = device, watch = null, isEmergency = emergency),
        )
    }

    @Test
    fun tapLoadsDevicesForThePicker() {
        assertEquals(TalkOnStart.LoadDevices, TalkOnEntry.start("102", false, TalkOn.Watch, WatchLineStatus.READY, emergency))
    }

    @Test
    fun quickWithADeviceOrNothingRememberedLoadsDevices() {
        assertEquals(TalkOnStart.LoadDevices, TalkOnEntry.start("102", true, device, null, emergency))
        assertEquals(TalkOnStart.LoadDevices, TalkOnEntry.start("102", true, null, null, emergency))
    }

    @Test
    fun quickWatchWaitsForTheStatusThenGoes() {
        assertEquals(TalkOnStart.NeedStatus, TalkOnEntry.start("102", true, TalkOn.Watch, null, emergency))
        assertEquals(
            TalkOnStart.Go(CallRoute.OnWatch("102")),
            TalkOnEntry.start("102", true, TalkOn.Watch, WatchLineStatus.READY, emergency),
        )
    }

    @Test
    fun quickWatchThatCannotTakeCallsAsks() {
        assertEquals(
            TalkOnStart.Ask(TalkOnReason.NO_NETWORK),
            TalkOnEntry.start("102", true, TalkOn.Watch, WatchLineStatus.NO_NETWORK, emergency),
        )
    }
}
