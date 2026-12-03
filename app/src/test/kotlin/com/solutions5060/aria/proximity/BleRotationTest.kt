package com.solutions5060.aria.proximity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BleRotationTest {

    private val a = "aa".repeat(12)
    private val b = "bb".repeat(12)
    private val rot = 1_000_000L
    private val grant = BleGrant(a, rot, b)

    @Test
    fun theCurrentTokenIsSentUntilItRotates() {
        assertEquals(BleStep.Advertise(a, rot), BleRotation.step(grant, 0))
        assertEquals(BleStep.Advertise(a, rot), BleRotation.step(grant, rot - 1))
    }

    @Test
    fun atRotationTheNextTokenTakesOverByTheDevicesOwnClock() {
        val step = BleRotation.step(grant, rot)
        assertEquals(BleStep.Advertise(b, rot + BleContract.WINDOW_MS), step)
    }

    @Test
    fun withoutANextTokenAtRotationNothingIsSent() {
        assertEquals(BleStep.Idle, BleRotation.step(BleGrant(a, rot, null), rot))
    }

    @Test
    fun aTokenMoreThan30SecondsPastItsWindowIsNeverKeptOnTheAir() {
        val end = rot + BleContract.WINDOW_MS
        assertEquals(BleStep.Advertise(b, end), BleRotation.step(grant, end + BleContract.GRACE_MS))
        assertEquals(BleStep.Idle, BleRotation.step(grant, end + BleContract.GRACE_MS + 1))
    }

    @Test
    fun noGrantIsNothing() {
        assertEquals(BleStep.Idle, BleRotation.step(null, 0))
    }

    @Test
    fun theFirstFetchIsImmediate() {
        assertEquals(0L, BleRotation.fetchDelayMs(null, 0, null, 0))
    }

    @Test
    fun withAGrantTheNextFetchIsJustAfterTheRotation() {
        assertEquals(rot + 1_000L - 10, BleRotation.fetchDelayMs(grant, 10, 0, 0))
        // After the rotation it is due, but not within 5 s of the last one.
        assertEquals(0L, BleRotation.fetchDelayMs(grant, rot + 2_000, rot - 100_000, 0))
        assertEquals(3_000L, BleRotation.fetchDelayMs(grant, rot + 2_000, rot + 0, 0))
    }

    @Test
    fun aFetchIsNeverSoonerThanFiveSecondsAfterTheLast() {
        assertEquals(5_000L, BleRotation.fetchDelayMs(null, 100, 100, 0))
        assertEquals(2_000L, BleRotation.fetchDelayMs(null, 103_000, 100_000, 0))
    }

    @Test
    fun failuresBackOffAndStopAtFiveMinutes() {
        val delays = (1..8).map { BleRotation.fetchDelayMs(null, 1_000_000, 0, it) }
        assertEquals(30_000L, delays[0])
        assertEquals(60_000L, delays[1])
        assertEquals(120_000L, delays[2])
        assertTrue(delays.all { it <= 300_000L })
        assertEquals(300_000L, delays.last())
    }
}
