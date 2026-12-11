package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallDisplayTest {
    @Test
    fun twoWordNameSplitsIntoFirstAndLast() {
        assertEquals("Alexandra" to "Montgomery-Smith", NameLines.split("Alexandra Montgomery-Smith"))
    }

    @Test
    fun longerNameSplitsWhereTheLinesBalance() {
        assertEquals("Maria Gonzalez" to "Whitfield", NameLines.split("Maria Gonzalez Whitfield"))
        assertEquals("Jo Ann" to "Smithsonian-Barrow", NameLines.split("Jo Ann Smithsonian-Barrow"))
    }

    @Test
    fun singleWordOrNumberStaysOnOneLine() {
        assertEquals("Reception" to null, NameLines.split("Reception"))
        assertEquals("(303) 555-0142" to null, NameLines.split("(303) 555-0142"))
    }

    @Test
    fun extraSpacesAreCollapsed() {
        assertEquals("Ann" to "Lee", NameLines.split("  Ann   Lee "))
    }

    @Test
    fun clockCountsFromTheOriginalStartOfAMovedCall() {
        assertEquals(87L, CallClock.elapsedSeconds(connectedAtElapsed = 9_000L, nowElapsed = 10_000L, originalStartMillis = 1_000_000L, nowEpochMillis = 1_087_500L))
        assertEquals(1L, CallClock.elapsedSeconds(connectedAtElapsed = 9_000L, nowElapsed = 10_000L, originalStartMillis = null, nowEpochMillis = 0L))
        assertNull(CallClock.elapsedSeconds(connectedAtElapsed = null, nowElapsed = 10_000L, originalStartMillis = null, nowEpochMillis = 0L))
        assertEquals(0L, CallClock.elapsedSeconds(null, 0L, originalStartMillis = 5_000L, nowEpochMillis = 1_000L))
    }

    @Test
    fun clockFormat() {
        assertEquals("0:05", CallClock.format(5))
        assertEquals("1:27", CallClock.format(87))
        assertEquals("1:02:05", CallClock.format(3_725))
    }

    @Test
    fun oneTapTargetIsTheNearbyDeviceElseTheFirst() {
        val desk = device("r1", "Desk phone")
        val pixel = device("r2", "Pixel 9 Pro", nearby = true)
        assertEquals(pixel, MoveTargets.oneTap(listOf(desk, pixel)))
        assertEquals(desk, MoveTargets.oneTap(listOf(desk, device("r3", "Laptop"))))
        assertNull(MoveTargets.oneTap(emptyList()))
    }

    @Test
    fun deviceKinds() {
        assertEquals(DeviceKind.WATCH, DeviceKinds.of("Pixel Watch 3"))
        assertEquals(DeviceKind.DESK, DeviceKinds.of("Desk phone"))
        assertEquals(DeviceKind.DESK, DeviceKinds.of("Front office", "Yealink SIP-T54W"))
        assertEquals(DeviceKind.COMPUTER, DeviceKinds.of("Josh's Mac"))
        assertEquals(DeviceKind.COMPUTER, DeviceKinds.of("Aria", "Aria Desktop/0.8.0 (Windows)"))
        assertEquals(DeviceKind.PHONE, DeviceKinds.of("Pixel 9 Pro"))
        // "machine" contains "mac" but is not a computer name.
        assertEquals(DeviceKind.PHONE, DeviceKinds.of("Machine shop"))
    }

    @Test
    fun volumeFraction() {
        assertEquals(0.5f, VolumeLevel.fraction(3, 1, 5), 0.0001f)
        assertEquals(1f, VolumeLevel.fraction(9, 0, 5), 0.0001f)
        assertEquals(0f, VolumeLevel.fraction(2, 2, 2), 0.0001f)
    }

    private fun device(id: String, label: String, nearby: Boolean = false) =
        MoveDevice(id, label, null, null, online = true, nearby = nearby)
}
