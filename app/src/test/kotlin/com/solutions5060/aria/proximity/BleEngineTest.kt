package com.solutions5060.aria.proximity

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val WINDOW = BleContract.WINDOW_MS

/** A window boundary (a multiple of 900 s since the epoch); the tests start 100 s into the window after it. */
private const val BASE = 1_796_126_400_000L

private fun tokenOf(window: Long) = "%024x".format(window)
private fun windowAt(wall: Long) = wall / WINDOW

private open class FakeRadio : BleRadio {
    val events = mutableListOf<String>()
    var advertising: String? = null
    var scanning = false
    var scanStarts = 0
    var startScanOk = true
    private var onHeard: ((String, Int) -> Unit)? = null
    private var onFailed: ((Int) -> Unit)? = null

    var advertiseFailures = 0
    var advertiseAttempts = 0

    override fun startAdvertising(payload: ByteArray): Boolean {
        advertiseAttempts++
        if (advertiseFailures > 0) {
            advertiseFailures--
            return false
        }
        val token = BleContract.tokenFromPayload(payload)!!
        // Two advertisements are never on the air together.
        check(advertising == null) { "started $token while ${advertising} is still advertising" }
        advertising = token
        events += "adv:$token"
        return true
    }

    override fun stopAdvertising() {
        if (advertising != null) events += "advStop"
        advertising = null
    }

    override fun startScan(onHeard: (String, Int) -> Unit, onFailed: (Int) -> Unit): Boolean {
        if (!startScanOk) return false
        this.onHeard = onHeard
        this.onFailed = onFailed
        scanning = true
        scanStarts++
        return true
    }

    override fun stopScan() {
        scanning = false
    }

    fun hear(token: String, rssi: Int = -60) = onHeard?.invoke(token, rssi)
    fun failScan() = onFailed?.invoke(2)
}

private class FakeBackend(private val clock: BleClock) : BleBackend {
    val fetchTimes = mutableListOf<Long>()
    val reports = mutableListOf<Triple<Long, String?, List<BleSeen>>>()
    var tokenResult: ((Long) -> BleTokenResult)? = null
    var reportResult = BleReportResult.Ok

    override suspend fun fetchToken(): BleTokenResult {
        val now = clock.wallMillis()
        fetchTimes += now
        tokenResult?.let { return it(now) }
        val w = windowAt(now)
        return BleTokenResult.Ok(BleGrant(tokenOf(w), (w + 1) * WINDOW, tokenOf(w + 1)))
    }

    override suspend fun report(networkHash: String?, seen: List<BleSeen>): BleReportResult {
        reports += Triple(clock.monoMillis(), networkHash, seen)
        return reportResult
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class BleEngineTest {

    private class Rig(val test: TestScope) {
        val clock = object : BleClock {
            override fun wallMillis() = BASE + 100_000 + test.currentTime
            override fun monoMillis() = test.currentTime
        }
        val radio = FakeRadio()
        val backend = FakeBackend(clock)
        var hash: String? = "net"
        val stops = mutableListOf<BleStopReason>()
        val engine = BleEngine(test.backgroundScope, radio, backend, clock, { hash }, { stops += it })

        fun advance(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }
    }

    private fun TestScope.rig() = Rig(this)

    @Test
    fun startingFetchesATokenAdvertisesItAndScans() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1)
        assertEquals(listOf(tokenOf(windowAt(BASE))), listOf(r.radio.advertising))
        assertTrue(r.radio.scanning)
        assertEquals(1, r.backend.fetchTimes.size)
    }

    @Test
    fun nothingHappensUntilStarted() = runTest {
        val r = rig()
        r.advance(60_000)
        assertEquals(0, r.backend.fetchTimes.size)
        assertTrue(r.radio.events.isEmpty())
        assertEquals(0, r.radio.scanStarts)
    }

    @Test
    fun atRotationTheOldAdvertisementStopsAndTheNextTokenStartsOnTheClock() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1)
        val w = windowAt(BASE)
        // Just before rotates_at (800 s after the start): still the old token.
        r.advance(WINDOW - 100_000 - 2)
        assertEquals(tokenOf(w), r.radio.advertising)
        r.advance(2)
        assertEquals(tokenOf(w + 1), r.radio.advertising)
        assertEquals(listOf("adv:${tokenOf(w)}", "advStop", "adv:${tokenOf(w + 1)}"), r.radio.events)
    }

    @Test
    fun itFetchesAgainOnceAfterEachRotationAndKeepsTheSameAdvertisementAfterIt() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(WINDOW - 100_000 + 10_000)
        assertEquals(2, r.backend.fetchTimes.size)
        val rotatesAt = BASE + WINDOW
        assertTrue(r.backend.fetchTimes[1] in rotatesAt..rotatesAt + 2_000)
        // The refetched current token is the one already on the air: no restart, so no new address.
        assertEquals(3, r.radio.events.size)
        // One whole window later, one more fetch: no polling in between.
        r.advance(WINDOW)
        assertEquals(3, r.backend.fetchTimes.size)
    }

    @Test
    fun aRateLimitedFetchBacksOffLikeAnyOtherFailure() = runTest {
        val r = rig()
        r.backend.tokenResult = { BleTokenResult.RateLimited }
        r.engine.start()
        r.advance(10 * 60_000)
        r.backend.fetchTimes.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 5_000) }
        // 0, 30, 90, 210, 450 s: not one every five seconds.
        assertTrue("fetches: ${r.backend.fetchTimes.size}", r.backend.fetchTimes.size <= 6)
        assertNull(r.radio.advertising)
    }

    @Test
    fun anAdvertisementThatFailsToStartIsRetriedWithABackoffNotAtTheNextRotation() = runTest {
        val r = rig()
        r.radio.advertiseFailures = 2
        r.engine.start()
        r.advance(1)
        assertNull(r.radio.advertising)
        // Retries after 5 s, then 10 s.
        r.advance(5_000)
        assertEquals(2, r.radio.advertiseAttempts)
        assertNull(r.radio.advertising)
        r.advance(10_000)
        assertEquals(3, r.radio.advertiseAttempts)
        assertEquals(tokenOf(windowAt(BASE)), r.radio.advertising)
        // On the air: no more attempts.
        r.advance(60_000)
        assertEquals(3, r.radio.advertiseAttempts)
    }

    @Test
    fun retryNowTriesAFailedAdvertisementAtOnce() = runTest {
        val r = rig()
        r.radio.advertiseFailures = 1
        r.engine.start()
        r.advance(1)
        assertNull(r.radio.advertising)
        r.engine.retryNow()
        r.advance(1)
        assertEquals(tokenOf(windowAt(BASE)), r.radio.advertising)
    }

    @Test
    fun failedFetchesBackOffInsteadOfPolling() = runTest {
        val r = rig()
        r.backend.tokenResult = { BleTokenResult.Failed }
        r.engine.start()
        r.advance(10 * 60_000)
        // 0, 30, 90, 210, 450 s ... not one every few seconds.
        assertTrue("fetches: ${r.backend.fetchTimes.size}", r.backend.fetchTimes.size <= 6)
    }

    @Test
    fun aForbiddenTokenStopsEverythingAtOnce() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1)
        r.backend.tokenResult = { BleTokenResult.OptedOut }
        // The next fetch is at the rotation.
        r.advance(WINDOW)
        assertEquals(listOf(BleStopReason.OptedOut), r.stops)
        assertNull(r.radio.advertising)
        assertFalse(r.radio.scanning)
        assertFalse(r.engine.isRunning())
        val fetches = r.backend.fetchTimes.size
        r.advance(2 * WINDOW)
        assertEquals(fetches, r.backend.fetchTimes.size)
    }

    @Test
    fun aMissingRegistrationStopsEverythingToo() = runTest {
        val r = rig()
        r.backend.tokenResult = { BleTokenResult.NoRegistration }
        r.engine.start()
        r.advance(1)
        assertEquals(listOf(BleStopReason.NoRegistration), r.stops)
        assertNull(r.radio.advertising)
        assertFalse(r.radio.scanning)
        assertFalse(r.engine.isRunning())
    }

    @Test
    fun aRotationWithNoUsableNextTokenStopsAdvertisingAndNeverSendsTheOldOne() = runTest {
        val r = rig()
        val w = windowAt(BASE)
        var first = true
        r.backend.tokenResult = { now ->
            if (first) {
                first = false
                BleTokenResult.Ok(BleGrant(tokenOf(w), (w + 1) * WINDOW, null))
            } else {
                BleTokenResult.Failed
            }
        }
        r.engine.start()
        r.advance(1)
        assertEquals(tokenOf(w), r.radio.advertising)
        r.advance(WINDOW)
        assertNull(r.radio.advertising)
        assertEquals("advStop", r.radio.events.last())
    }

    @Test
    fun stoppingCancelsAdvertisingScanningAndReporting() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1)
        r.radio.hear(tokenOf(99))
        r.engine.stop()
        assertNull(r.radio.advertising)
        assertFalse(r.radio.scanning)
        val fetches = r.backend.fetchTimes.size
        r.advance(3 * WINDOW)
        assertEquals(fetches, r.backend.fetchTimes.size)
        assertTrue(r.backend.reports.isEmpty())
    }

    @Test
    fun startingTwiceStartsOnce() = runTest {
        val r = rig()
        r.engine.start()
        r.engine.start()
        r.advance(1)
        assertEquals(1, r.backend.fetchTimes.size)
        assertEquals(1, r.radio.scanStarts)
    }

    // Reporting ----------------------------------------------------------

    @Test
    fun nothingHeardSendsNothing() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(5 * 60_000)
        assertTrue(r.backend.reports.isEmpty())
    }

    @Test
    fun aTokenFirstHeardIsReportedAtOnceWithItsAgeSignalAndTheNetworkHash() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1_000)
        r.radio.hear(tokenOf(99), -62)
        r.advance(1)
        assertEquals(1, r.backend.reports.size)
        val (_, hash, seen) = r.backend.reports.single()
        assertEquals("net", hash)
        assertEquals(listOf(BleSeen(tokenOf(99), 0, -62)), seen)
    }

    @Test
    fun reportsRepeatEveryTwentySecondsWhileHeardAndAgeIsFromTheLastHearing() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1_000)
        r.radio.hear(tokenOf(99))
        r.advance(1)
        // Heard again 15 s in; the report at 20 s carries an age of about 5 s.
        r.advance(15_000)
        r.radio.hear(tokenOf(99))
        r.advance(10_000)
        assertEquals(2, r.backend.reports.size)
        // Heard 15 s in, reported at 20 s: just under 5 s, in whole seconds rounded down.
        assertEquals(4, r.backend.reports[1].third.single().ageSecs)
        val gap = r.backend.reports[1].first - r.backend.reports[0].first
        assertTrue("gap $gap", gap in 10_000L..30_000L)
    }

    @Test
    fun aSecondNewTokenWaitsForTheTenSecondMinimumAndThenGoesAtOnce() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1_000)
        r.radio.hear(tokenOf(98))
        r.advance(1)
        r.advance(2_000)
        r.radio.hear(tokenOf(99))
        r.advance(5_000)
        assertEquals(1, r.backend.reports.size)
        r.advance(4_000)
        assertEquals(2, r.backend.reports.size)
        assertEquals(setOf(tokenOf(98), tokenOf(99)), r.backend.reports[1].third.map { it.token }.toSet())
        val gap = r.backend.reports[1].first - r.backend.reports[0].first
        assertTrue("gap $gap", gap >= 10_000L)
    }

    @Test
    fun noTwoReportsAreCloserThanTenSecondsWhateverIsHeard() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1_000)
        repeat(100) {
            r.radio.hear(tokenOf(1000L + it))
            r.advance(1_000)
        }
        assertTrue(r.backend.reports.size >= 5)
        r.backend.reports.zipWithNext().forEach { (a, b) -> assertTrue(b.first - a.first >= 10_000L) }
    }

    @Test
    fun aReportHoldsAtMost32Entries() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1_000)
        repeat(50) { r.radio.hear(tokenOf(2000L + it), -it) }
        r.advance(1)
        assertEquals(32, r.backend.reports.single().third.size)
    }

    @Test
    fun aTokenNotHeardFor120SecondsDropsOutOfReports() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1_000)
        r.radio.hear(tokenOf(99))
        r.advance(1)
        r.advance(130_000)
        // Nothing heard since: nothing more is sent after it ages out.
        val count = r.backend.reports.size
        r.advance(60_000)
        assertEquals(count, r.backend.reports.size)
        r.backend.reports.forEach { (_, _, seen) -> assertTrue(seen.all { it.ageSecs in 0..120 }) }
    }

    @Test
    fun theDevicesOwnTokenIsNeverReported() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1_000)
        r.radio.hear(tokenOf(windowAt(BASE)))
        r.advance(30_000)
        assertTrue(r.backend.reports.isEmpty())
    }

    @Test
    fun aRefusedReportWaitsItsTurnAndIsRetriedWithTheTokenStillUnreported() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1_000)
        r.backend.reportResult = BleReportResult.RateLimited
        r.radio.hear(tokenOf(99))
        r.advance(1)
        assertEquals(1, r.backend.reports.size)
        r.advance(5_000)
        assertEquals(1, r.backend.reports.size)
        r.backend.reportResult = BleReportResult.Ok
        r.radio.hear(tokenOf(99))
        r.advance(6_000)
        assertEquals(2, r.backend.reports.size)
    }

    // Scanning -----------------------------------------------------------

    @Test
    fun aFailedScanIsRestartedThroughTheLimiterNeverMoreThanFourTimesInThirtySeconds() = runTest {
        val r = rig()
        r.engine.start()
        r.advance(1)
        repeat(30) {
            r.radio.failScan()
            r.advance(1_000)
        }
        // 30 s of failures: starts at 0, 10, 20, then 30 at the earliest.
        assertTrue("starts ${r.radio.scanStarts}", r.radio.scanStarts <= 4)
        assertTrue(r.radio.scanStarts >= 3)
    }

    @Test
    fun aScanThatCannotStartIsTriedAgainNoSoonerThanTenSeconds() = runTest {
        val r = rig()
        r.radio.startScanOk = false
        r.engine.start()
        r.advance(25_000)
        r.radio.startScanOk = true
        r.advance(10_000)
        assertTrue(r.radio.scanning)
    }
}

// The loops run on real threads here: the point is what stop() does while a step is mid-flight.
class BleEngineStopRaceTest {

    private class BlockingRadio : FakeRadio() {
        val inStart = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)

        override fun startAdvertising(payload: ByteArray): Boolean {
            inStart.countDown()
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            return super.startAdvertising(payload)
        }
    }

    @Test
    fun stopDuringAnAdvertisementStartLeavesNothingOnTheAir() {
        val clock = object : BleClock {
            override fun wallMillis() = BASE + 100_000
            override fun monoMillis() = System.nanoTime() / 1_000_000
        }
        val radio = BlockingRadio()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        try {
            val engine = BleEngine(scope, radio, FakeBackend(clock), clock, { null })
            engine.start()
            assertTrue(radio.inStart.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val stopper = Thread { engine.stop() }
            stopper.start()
            Thread.sleep(200)
            radio.release.countDown()
            stopper.join(5_000)
            assertFalse(engine.isRunning())
            assertNull(radio.advertising)
            assertFalse(radio.scanning)
            // And nothing starts again afterwards.
            Thread.sleep(200)
            assertNull(radio.advertising)
        } finally {
            scope.cancel()
        }
    }
}
