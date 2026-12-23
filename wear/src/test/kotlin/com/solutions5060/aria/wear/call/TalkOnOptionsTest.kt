package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.wear.status.WatchLineStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkOnOptionsTest {
    private fun device(id: String, label: String = id, can: Boolean = true, current: Boolean = false, online: Boolean = true) =
        MoveDevice(id, label, null, null, online, canPlaceCalls = can, current = current)

    private val pixel = device("r1", "Pixel")
    private val desk = device("r2", "Desk phone")

    @Test
    fun watchFirstThenDevices() {
        val options = TalkOnOptions.build("102", WatchLineStatus.READY, listOf(pixel, desk), "own")
        assertEquals(
            listOf<TalkOn>(TalkOn.Watch, TalkOn.Device("r1", "Pixel"), TalkOn.Device("r2", "Desk phone")),
            options.map { it.target },
        )
        assertTrue(options.all { it.enabled && it.reason == null })
    }

    @Test
    fun watchDisabledWithReasonWhenOffline() {
        val options = TalkOnOptions.build("102", WatchLineStatus.NO_NETWORK, listOf(pixel), "own")
        assertEquals(false, options[0].enabled)
        assertEquals(TalkOnReason.NO_NETWORK, options[0].reason)
        assertTrue(options[1].enabled)
    }

    @Test
    fun watchReasonsFollowTheLineStatus() {
        fun reason(s: WatchLineStatus) = TalkOnOptions.build("102", s, emptyList(), null)[0].reason
        assertEquals(null, reason(WatchLineStatus.WAITING_FOR_PUSH))
        assertEquals(TalkOnReason.NOT_REGISTERED, reason(WatchLineStatus.NOT_REGISTERED))
        assertEquals(TalkOnReason.NEEDS_PAIRING, reason(WatchLineStatus.NEEDS_PAIRING))
        assertEquals(TalkOnReason.NEEDS_PAIRING, reason(WatchLineStatus.UNPAIRED))
    }

    @Test
    fun currentAndOwnAreLeftOut() {
        val options = TalkOnOptions.build(
            "102",
            WatchLineStatus.READY,
            listOf(device("c", current = true), device("own"), pixel),
            "own",
        )
        assertEquals(listOf<TalkOn>(TalkOn.Watch, TalkOn.Device("r1", "Pixel")), options.map { it.target })
    }

    @Test
    fun devicesThatCannotPlaceCallsAreLeftOut() {
        val options = TalkOnOptions.build("102", WatchLineStatus.READY, listOf(device("x", can = false), pixel), null)
        assertEquals(listOf<TalkOn>(TalkOn.Watch, TalkOn.Device("r1", "Pixel")), options.map { it.target })
    }

    @Test
    fun offlineDeviceIsDisabledAsUnavailable() {
        val options = TalkOnOptions.build("102", WatchLineStatus.READY, listOf(device("r3", online = false)), null)
        assertEquals(false, options[1].enabled)
        assertEquals(TalkOnReason.DEVICE_UNAVAILABLE, options[1].reason)
    }

    @Test
    fun featureCodeDisablesDevices() {
        val options = TalkOnOptions.build("*97", WatchLineStatus.READY, listOf(pixel, desk), "own")
        assertTrue(options[0].enabled)
        assertTrue(options.drop(1).all { !it.enabled && it.reason == TalkOnReason.NOT_A_NUMBER })
    }

    @Test
    fun noDevicesStillOffersWatch() {
        val options = TalkOnOptions.build("102", WatchLineStatus.READY, emptyList(), "own")
        assertEquals(listOf<TalkOn>(TalkOn.Watch), options.map { it.target })
    }
}
