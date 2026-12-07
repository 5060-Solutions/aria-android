package com.solutions5060.aria.watch

import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeStore(
    override var generation: Long = 1,
    override var deviceId: String? = "w1",
    override var paired: Boolean = true,
    override var watchName: String? = "Watch",
    override var nodeId: String? = "n1",
    override var lastSeq: Long = 0,
) : WatchPairingStore

/** A PBX that keeps the stored seq and state, ignores a seq <= the stored one, and echoes what it holds. */
private class FakeServer {
    var storedSeq = 0L
    var storedConnected: Boolean? = null

    fun receive(body: String): Long {
        val seq = seqOf(body)
        if (seq > storedSeq) {
            storedSeq = seq
            storedConnected = body.contains("\"connected\":true")
        }
        return storedSeq
    }
}

private fun seqOf(body: String): Long = Regex("\"seq\":(\\d+)").find(body)!!.groupValues[1].toLong()
private fun withoutSeq(body: String): String = body.replace(Regex(",\"seq\":\\d+"), "")

@OptIn(ExperimentalCoroutinesApi::class)
class WatchConnectedSyncTest {
    private class Rig(val test: TestScope, val store: WatchPairingStore = FakeStore()) {
        val bodies = mutableListOf<String>()
        val seqs = mutableListOf<Long>()
        val attempts = mutableListOf<String>()
        val server = FakeServer()
        var echoOverride: Long? = null
        var echoConnected: Boolean? = null
        val echoQueue = ArrayDeque<WatchConnectedEcho>()
        val logs = mutableListOf<String>()
        var failWith: Exception? = null
        var reachableNow: Boolean? = true
        var hang: CompletableDeferred<Unit>? = null
        val sync = WatchConnectedSync(
            store,
            test.backgroundScope,
            { test.testScheduler.currentTime },
            { _, body ->
                attempts += body
                failWith?.let { throw it }
                if (body.contains("\"connected\":true")) hang?.await()
                bodies += withoutSeq(body)
                seqs += seqOf(body)
                if (echoQueue.isNotEmpty()) return@WatchConnectedSync echoQueue.removeFirst()
                val seq = echoOverride ?: server.receive(body)
                WatchConnectedEcho(seq, echoConnected)
            },
            { logs += it },
            { reachableNow },
            UnconfinedTestDispatcher(test.testScheduler),
        )
    }

    private val on = """{"watch_connected":{"device_id":"w1","connected":true}}"""
    private val off = """{"watch_connected":{"device_id":"w1","connected":false}}"""

    private suspend fun TestScope.passMillis(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test fun reportsLinkChangesAndRepeatsEveryThirtySeconds() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        assertEquals(listOf(on), rig.bodies)
        passMillis(30_000L - 1)
        assertEquals(1, rig.bodies.size)
        passMillis(1)
        assertEquals(listOf(on, on), rig.bodies)
        rig.sync.onLink(false)
        assertEquals(listOf(on, on, off), rig.bodies)
        passMillis(20 * 60_000L)
        assertEquals(3, rig.bodies.size)
    }

    @Test fun quietWhenUnpaired() = runTest {
        val rig = Rig(this, FakeStore(deviceId = null, paired = false))
        rig.sync.onLink(true)
        assertTrue(rig.bodies.isEmpty())
    }

    @Test fun refusedReportIsLoggedAndNotRetriedUntilTheNextEvent() = runTest {
        val rig = Rig(this)
        rig.failWith = PbxApiClient.HttpException(404, "not found")
        rig.sync.onLink(true)
        assertEquals(listOf("watch link report refused (404)"), rig.logs)
        passMillis(5 * 60_000L)
        assertEquals(1, rig.logs.size)
        rig.failWith = null
        rig.sync.onLink(true)
        assertEquals(listOf(on), rig.bodies)
    }

    @Test fun serverErrorIsRetriedLikeANetworkError() = runTest {
        val rig = Rig(this)
        rig.failWith = PbxApiClient.HttpException(500, "boom")
        rig.sync.onLink(true)
        assertEquals(listOf("watch link report failed (500)"), rig.logs)
        rig.failWith = null
        passMillis(30_000L)
        assertEquals(listOf(on), rig.bodies)
    }

    @Test fun aFailedReportIsRetriedOnEveryThirtySecondTickUntilItGoesThrough() = runTest {
        val rig = Rig(this)
        rig.failWith = PbxApiClient.HttpException(503, "down")
        rig.sync.onLink(true)
        passMillis(30_000L)
        passMillis(30_000L)
        assertEquals(listOf("watch link report failed (503)"), rig.logs)
        rig.failWith = null
        passMillis(30_000L)
        assertEquals(listOf(on), rig.bodies)
        passMillis(30_000L)
        assertEquals(listOf(on, on), rig.bodies)
    }

    @Test fun noReportEverCarriesAnAge() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        passMillis(5 * 60_000L)
        rig.sync.onLink(false)
        assertTrue(rig.bodies.size > 2)
        assertTrue(rig.bodies.none { it.contains("age_secs") })
    }

    @Test fun networkErrorRetriesSoonAfterTheFirstFailure() = runTest {
        val rig = Rig(this)
        rig.failWith = java.io.IOException("down")
        rig.sync.onLink(true)
        rig.failWith = null
        passMillis(30_000L)
        assertEquals(listOf(on), rig.bodies)
    }

    @Test fun aTickThatFindsTheWatchUnreachableReportsNotConnectedAndStops() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.reachableNow = false
        passMillis(30_000L)
        assertEquals(listOf(on, off), rig.bodies)
        passMillis(20 * 60_000L)
        assertEquals(2, rig.bodies.size)
    }

    @Test fun linkEventAsksWhatIsReachableInsteadOfTrustingTheEvent() = runTest {
        val rig = Rig(this)
        rig.reachableNow = false
        rig.sync.onLinkEvent(fallback = true)
        assertTrue(rig.bodies.isEmpty())
        rig.reachableNow = null
        rig.sync.onLinkEvent(fallback = true)
        assertEquals(listOf(on), rig.bodies)
    }

    @Test fun connectingTwiceRunsOneLoop() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.sync.onLink(true)
        assertEquals(1, rig.bodies.size)
        passMillis(30_000L)
        // One repeat, not two: the second connect started no second loop.
        assertEquals(2, rig.bodies.size)
    }

    @Test fun unpairingReportsNotConnectedOnceAndStopsTheCadence() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.sync.onUnpaired("w1")
        assertEquals(listOf(on, off), rig.bodies)
        rig.store.paired = false
        passMillis(20 * 60_000L)
        assertEquals(2, rig.bodies.size)
    }

    @Test fun aDisconnectCancelsAConnectedReportThatOnlyEndsOnCancel() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.hang = CompletableDeferred()
        passMillis(30_000L)
        launch { rig.sync.onLink(false) }
        runCurrent()
        assertEquals(listOf(on, off), rig.bodies)
    }

    @Test fun anUnpairCancelsAConnectedReportThatOnlyEndsOnCancel() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.hang = CompletableDeferred()
        passMillis(30_000L)
        launch { rig.sync.onUnpaired("w1") }
        runCurrent()
        assertEquals(listOf(on, off), rig.bodies)
    }

    @Test fun aRefusedReportEndsTheLoopAndTheNextEventRestartsIt() = runTest {
        val rig = Rig(this)
        rig.failWith = PbxApiClient.HttpException(422, "no")
        rig.sync.onLink(true)
        rig.failWith = null
        passMillis(5 * 60_000L)
        assertTrue(rig.bodies.isEmpty())
        rig.sync.onLink(true)
        assertEquals(listOf(on), rig.bodies)
        passMillis(30_000L)
        assertEquals(listOf(on, on), rig.bodies)
    }

    @Test fun aDisconnectCancelsAFirstConnectedReportAndStillReportsNotConnected() = runTest {
        val rig = Rig(this)
        rig.hang = CompletableDeferred()
        launch { rig.sync.onLink(true) }
        runCurrent()
        assertTrue(rig.bodies.isEmpty())
        launch { rig.sync.onLink(false) }
        runCurrent()
        // The first true may have reached the PBX, so the false must follow.
        assertEquals(listOf(off), rig.bodies)
    }

    @Test fun aDisconnectAfterAFirstConnectedReportThatFailedUnknownlyStillReportsNotConnected() = runTest {
        val rig = Rig(this)
        rig.failWith = java.io.IOException("timed out")
        rig.sync.onLink(true)
        rig.failWith = null
        rig.sync.onLink(false)
        assertEquals(listOf(off), rig.bodies)
    }

    @Test fun aDisconnectNeverConnectedSendsNothing() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(false)
        assertTrue(rig.bodies.isEmpty())
    }

    @Test fun aFailureStreakIsLoggedOnceAndALaterFailureLogsAgainAfterASuccess() = runTest {
        val rig = Rig(this)
        rig.failWith = PbxApiClient.HttpException(401, "no")
        rig.sync.onLink(true)
        passMillis(30_000L)
        passMillis(30_000L)
        assertEquals(1, rig.logs.size)
        rig.failWith = null
        passMillis(30_000L)
        rig.failWith = PbxApiClient.HttpException(401, "no")
        passMillis(30_000L)
        assertEquals(2, rig.logs.size)
    }

    @Test fun aDisconnectAfterARefusedConnectSendsNoFalse() = runTest {
        val rig = Rig(this)
        rig.failWith = PbxApiClient.HttpException(404, "not found")
        rig.sync.onLink(true)
        rig.failWith = null
        rig.sync.onLink(false)
        // The PBX never took the true, so there is nothing to take back.
        assertTrue(rig.bodies.isEmpty())
    }

    @Test fun aLoopCanceledBeforeItsBodyRunsNeverLeavesTheCallerWaiting() = runTest {
        val rig = Rig(this)
        val connect = launch { rig.sync.onLink(true) }
        val disconnect = launch { rig.sync.onLink(false) }
        runCurrent()
        assertTrue(connect.isCompleted)
        assertTrue(disconnect.isCompleted)
    }

    @Test fun aDisconnectAfterAnAcceptedTrueAndALaterRefusalStillSendsFalse() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.failWith = PbxApiClient.HttpException(422, "no")
        passMillis(30_000L)
        rig.failWith = null
        rig.sync.onLink(false)
        assertEquals(listOf(on, off), rig.bodies)
    }

    @Test fun aCanceledTrueArrivingLateCannotOverrideTheFalseThatFollowed() = runTest {
        val rig = Rig(this)
        rig.hang = CompletableDeferred()
        launch { rig.sync.onLink(true) }
        runCurrent()
        assertEquals(1, rig.attempts.size)
        rig.sync.onLink(false)
        assertEquals(listOf(off), rig.bodies)
        assertEquals(false, rig.server.storedConnected)
        // The canceled true was already on the wire: it lands after the false.
        rig.server.receive(rig.attempts[0])
        assertEquals(false, rig.server.storedConnected)
        assertTrue(seqOf(rig.attempts[0]) < seqOf(rig.attempts[1]))
    }

    @Test fun theCounterNeverGoesBackwardAcrossARestart() = runTest {
        val store = FakeStore()
        val first = Rig(this, store)
        first.sync.onLink(true)
        first.sync.onLink(false)
        // A restart: a new sync on the same store, whose clock (0) is earlier than the last seq.
        store.lastSeq = 5_000_000_000_000L
        val restarted = Rig(this, store)
        restarted.sync.onLink(true)
        assertEquals(listOf(5_000_000_000_001L), restarted.seqs)
    }

    @Test fun reportsInTheSameMillisecondGetDistinctIncreasingSeqs() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.sync.onLink(false)
        rig.sync.onLink(true)
        rig.sync.onLink(false)
        assertEquals(4, rig.seqs.size)
        assertEquals(rig.seqs.sorted().distinct(), rig.seqs)
        assertEquals(rig.seqs.last(), rig.store.lastSeq)
    }

    @Test fun theSeqIsPersistedBeforeThePostStarts() = runTest {
        val rig = Rig(this)
        rig.hang = CompletableDeferred()
        launch { rig.sync.onLink(true) }
        runCurrent()
        assertEquals(seqOf(rig.attempts[0]), rig.store.lastSeq)
        rig.hang!!.complete(Unit)
        runCurrent()
    }

    @Test fun anEchoOfAnotherSeqIsSuccessNotAFailure() = runTest {
        val rig = Rig(this)
        rig.echoOverride = 999_999_999_999_999L
        rig.sync.onLink(true)
        assertEquals(listOf("watch link report superseded"), rig.logs)
        passMillis(30_000L - 1)
        assertEquals(1, rig.bodies.size)
        passMillis(1)
        assertEquals(listOf(on, on), rig.bodies)
        rig.sync.onLink(false)
        assertEquals(listOf(on, on, off), rig.bodies)
    }

    @Test fun anEchoOfTheSentSeqLogsNothing() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        assertTrue(rig.logs.isEmpty())
    }

    @Test fun anEchoAboveOursRaisesOurCounterAndTheNextReportCatchesUp() = runTest {
        val rig = Rig(this)
        rig.echoOverride = 50_000L
        rig.sync.onLink(true)
        assertEquals(50_000L, rig.store.lastSeq)
        rig.echoOverride = null
        passMillis(30_000L)
        assertEquals(50_001L, rig.seqs.last())
    }

    @Test fun anEchoBelowOursNeverLowersTheCounter() = runTest {
        val rig = Rig(this)
        rig.store.lastSeq = 10_000L
        rig.echoOverride = 3L
        rig.sync.onLink(true)
        assertEquals(10_001L, rig.store.lastSeq)
    }

    @Test fun theSupersededLineIsLoggedOncePerStreak() = runTest {
        val rig = Rig(this)
        rig.echoOverride = 5_000L
        rig.sync.onLink(true)
        passMillis(30_000L)
        passMillis(30_000L)
        assertEquals(listOf("watch link report superseded"), rig.logs)
        rig.echoOverride = null
        passMillis(30_000L)
        rig.echoOverride = 9_000L
        passMillis(30_000L)
        assertEquals(2, rig.logs.size)
    }

    @Test fun aReportQueuedBehindTheLockAndCanceledNeverGetsASeqOrPosts() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.hang = CompletableDeferred()
        passMillis(30_000L)
        val seqAfterTick = rig.store.lastSeq
        val posts = rig.attempts.size
        val queued = launch { rig.sync.onLink(true) }
        runCurrent()
        queued.cancel()
        runCurrent()
        assertEquals(seqAfterTick, rig.store.lastSeq)
        assertEquals(posts, rig.attempts.size)
        rig.hang!!.complete(Unit)
        runCurrent()
    }

    @Test fun anAbsurdEchoLeavesTheCounterAloneAndLaterSeqsStillRise() = runTest {
        val rig = Rig(this)
        for (absurd in listOf(1L shl 53, Long.MAX_VALUE, 2_000_000_000_000_000L)) {
            rig.echoOverride = absurd
            val before = rig.store.lastSeq
            rig.sync.onLink(true)
            rig.sync.onLink(false)
            assertEquals(before + 2, rig.store.lastSeq)
            assertTrue(rig.logs.contains("watch link report superseded"))
        }
        assertEquals(rig.seqs.sorted().distinct(), rig.seqs)
    }

    @Test fun aCancelDuringTheHealStillRecordsTheAcceptedReport() = runTest {
        val store = object : WatchPairingStore by FakeStore() {
            var seq = 0L
            override var lastSeq: Long
                get() = seq
                set(value) {
                    if (value == 50_000L) throw kotlinx.coroutines.CancellationException("canceled mid-heal")
                    seq = value
                }
        }
        val rig = Rig(this, store)
        rig.echoOverride = 50_000L
        rig.sync.onLink(true)
        rig.echoOverride = null
        val posts = rig.attempts.size
        // The first true was accepted, so a repeat within 30 s sends nothing.
        rig.sync.onLink(true)
        assertEquals(posts, rig.attempts.size)
    }

    @Test fun aFalseIgnoredAsStaleTwiceLeavesTheTrueHeldAndALaterDropSendsFalseAgain() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.echoQueue += WatchConnectedEcho(50_000L, true)
        rig.echoQueue += WatchConnectedEcho(60_000L, true)
        rig.sync.onLink(false)
        val before = rig.bodies.size
        rig.sync.onLink(false)
        assertEquals(before + 1, rig.bodies.size)
        assertEquals(off, rig.bodies.last())
    }

    @Test fun aTrueIgnoredAsStaleLeavesFalseHeldAndTheNextTickSendsTrueAgain() = runTest {
        val rig = Rig(this)
        rig.echoOverride = 50_000L
        rig.echoConnected = false
        rig.sync.onLink(true)
        rig.echoOverride = null
        rig.echoConnected = null
        assertEquals(1, rig.bodies.size)
        passMillis(30_000L)
        assertEquals(listOf(on, on), rig.bodies)
    }

    @Test fun aStaleEchoWithoutConnectedKeepsTheStateWeSent() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.echoOverride = 50_000L
        rig.sync.onLink(false)
        rig.echoOverride = null
        val before = rig.bodies.size
        rig.sync.onLink(false)
        assertEquals(before, rig.bodies.size)
    }

    @Test fun aLowerEchoedSeqKeepsTheStateWeSent() = runTest {
        val rig = Rig(this)
        rig.store.lastSeq = 1_000L
        rig.echoQueue += WatchConnectedEcho(5L, false)
        rig.sync.onLink(true)
        val before = rig.bodies.size
        rig.sync.onLink(true)
        assertEquals(before, rig.bodies.size)
    }

    @Test fun aFalseIgnoredAsStaleIsSentOnceMoreAtOnceWithAFreshSeq() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.echoQueue += WatchConnectedEcho(50_000L, true)
        rig.sync.onLink(false)
        assertEquals(listOf(on, off, off), rig.bodies)
        assertTrue(rig.seqs[2] > 50_000L)
        assertTrue(rig.seqs[2] > rig.seqs[1])
        assertEquals(false, rig.server.storedConnected)
    }

    @Test fun theRetryOfAStaleFalseIsNotRepeatedWhenItIsIgnoredAgain() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.echoQueue += WatchConnectedEcho(50_000L, true)
        rig.echoQueue += WatchConnectedEcho(60_000L, true)
        rig.sync.onLink(false)
        assertEquals(listOf(on, off, off), rig.bodies)
        passMillis(5 * 60_000L)
        assertEquals(3, rig.bodies.size)
    }
}
