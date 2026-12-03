package com.solutions5060.aria.proximity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleSightingsTest {

    private fun tok(n: Int) = "%024x".format(n)

    @Test
    fun aHearingIsRecordedWithItsAgeAndStrongestSignal() {
        val s = BleSightings()
        assertTrue(s.heard(tok(1), -80, 1_000))
        assertFalse(s.heard(tok(1), -60, 4_000))
        assertFalse(s.heard(tok(1), -90, 5_000))
        assertEquals(listOf(BleSeen(tok(1), 4, -60)), s.snapshot(9_900))
    }

    @Test
    fun theAgeIsWholeSecondsRoundedDownAndNeverNegative() {
        assertEquals(0, BleSightings.ageSecs(999))
        assertEquals(7, BleSightings.ageSecs(7_999))
        assertEquals(0, BleSightings.ageSecs(-5))
    }

    @Test
    fun aTokenNotHeardFor120SecondsIsForgottenAndOneAtExactly120IsStillSent() {
        val s = BleSightings()
        s.heard(tok(1), -60, 0)
        assertEquals(120, s.snapshot(120_000).single().ageSecs)
        assertTrue(s.snapshot(120_001).isEmpty())
        assertTrue(s.isEmpty(120_001))
    }

    @Test
    fun aTokenHeardAgainAfterBeingForgottenIsNewAgain() {
        val s = BleSightings()
        s.heard(tok(1), -60, 0)
        s.markReported(listOf(tok(1)))
        assertFalse(s.hasUnreported(10_000))
        assertTrue(s.heard(tok(1), -60, 200_000))
        assertTrue(s.hasUnreported(200_000))
    }

    @Test
    fun theTwoTokensOfARotationAreTwoEntries() {
        val s = BleSightings()
        s.heard(tok(1), -60, 0)
        s.heard(tok(2), -61, 1_000)
        assertEquals(2, s.snapshot(2_000).size)
    }

    @Test
    fun atMost32AreReportedTheStrongestFirst() {
        val s = BleSightings()
        (1..40).forEach { s.heard(tok(it), -it, 0) }
        val out = s.snapshot(1_000)
        assertEquals(32, out.size)
        assertEquals(tok(1), out.first().token)
        assertEquals(-32, out.last().rssi)
    }

    @Test
    fun ownTokensAndNonTokensAreNeverRecorded() {
        val s = BleSightings()
        s.setOwn(tok(9))
        assertFalse(s.heard(tok(9), -40, 0))
        assertFalse(s.heard("not a token", -40, 0))
        assertFalse(s.heard("00112233445566778899aabbccddeeff", -40, 0))
        assertTrue(s.isEmpty(0))
    }

    @Test
    fun clearingForgetsEverything() {
        val s = BleSightings()
        s.heard(tok(1), -60, 0)
        s.clear()
        assertTrue(s.isEmpty(0))
    }
}

class BleReportGateTest {

    @Test
    fun theFirstReportIsDueAtOnce() {
        assertEquals(0L, BleReportGate().waitMs(0, true))
    }

    @Test
    fun aNewTokenWaitsOnlyForTheTenSecondMinimum() {
        val g = BleReportGate()
        g.markSent(100_000)
        assertEquals(10_000L, g.waitMs(100_000, true))
        assertEquals(3_000L, g.waitMs(107_000, true))
        assertEquals(0L, g.waitMs(110_000, true))
    }

    @Test
    fun aTokenAlreadyReportedWaitsForThePeriod() {
        val g = BleReportGate()
        g.markSent(100_000)
        assertEquals(20_000L, g.waitMs(100_000, false))
        assertEquals(0L, g.waitMs(120_000, false))
        // Inside the 10 to 30 s the contract asks for, and well inside the 60 s ceiling.
        assertTrue(BleReportGate.PERIOD_MS in 10_000L..30_000L)
    }

    @Test
    fun resetMakesTheNextReportDue() {
        val g = BleReportGate()
        g.markSent(100_000)
        g.reset()
        assertEquals(0L, g.waitMs(100_001, false))
    }
}

class BleScanStartLimiterTest {

    @Test
    fun theFirstStartIsImmediate() {
        assertEquals(0L, BleScanStartLimiter().waitMs(0))
    }

    @Test
    fun aRestartWaitsTenSecondsAfterTheLastStart() {
        val l = BleScanStartLimiter()
        l.recordStart(0)
        assertEquals(10_000L, l.waitMs(0))
        assertEquals(4_000L, l.waitMs(6_000))
        assertEquals(0L, l.waitMs(10_000))
    }

    @Test
    fun neverMoreThanFourStartsInAnyThirtySeconds() {
        val l = BleScanStartLimiter()
        var now = 0L
        val starts = mutableListOf<Long>()
        repeat(20) {
            now += l.waitMs(now)
            l.recordStart(now)
            starts += now
        }
        // Any 30 s window (half-open) holds at most 4 starts: Android's limit is 5.
        for (a in starts) assertTrue(starts.count { it >= a && it < a + 30_000 } <= 4)
    }

    @Test
    fun theWindowSlidesSoOldStartsStopCounting() {
        val l = BleScanStartLimiter()
        listOf(0L, 10_000L, 20_000L, 30_000L).forEach { l.recordStart(it) }
        // At 40 s the start at 0 and 10 s are out of the window.
        assertEquals(0L, l.waitMs(40_000))
    }
}

class BleGateTest {

    private fun run(
        optedIn: Boolean = true,
        signedIn: Boolean = true,
        supported: Boolean = true,
        permissions: Boolean = true,
        bluetoothOn: Boolean = true,
        active: Boolean = true,
    ) = BleGate.mayRun(optedIn, signedIn, supported, permissions, bluetoothOn, active)

    @Test
    fun runsOnlyWhenEveryConditionHolds() {
        assertTrue(run())
    }

    @Test
    fun anyOneMissingStopsIt() {
        assertFalse(run(optedIn = false))
        assertFalse(run(signedIn = false))
        assertFalse(run(supported = false))
        assertFalse(run(permissions = false))
        assertFalse(run(bluetoothOn = false))
        assertFalse(run(active = false))
    }
}
