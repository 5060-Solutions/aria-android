package com.solutions5060.aria.watch

import com.solutions5060.aria.move.MoveDevice
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private class TakeLink(var node: WatchNode? = WatchNode("w1", "Pixel Watch 3"), var fail: Boolean = false) : WatchLink {
    val sent = mutableListOf<Pair<String, String>>()
    val bytes = mutableListOf<ByteArray>()
    override suspend fun watchNode() = node
    override suspend fun reachableNodes() = listOfNotNull(node)
    override suspend fun send(nodeId: String, path: String, bytes: ByteArray) {
        if (fail) throw IllegalStateException("unreachable")
        sent += nodeId to path
        this.bytes += bytes
    }
    override suspend fun putState(state: WatchPairingState) = Unit
}

class WatchCallHandoffTest {
    private val take = WatchCallTake("c1", "+13035550142", "Alex", 1L, "Pixel 9 Pro")
    private val results = MutableSharedFlow<WatchCallTakeResult>(extraBufferCapacity = 8)
    private var fallbacks = 0
    private var gaveUp = 0
    private val followed = mutableListOf<Pair<String, String?>>()

    private fun handoff(link: WatchLink) = WatchCallHandoff(
        link = link,
        results = results,
        fallback = { fallbacks++ },
        follow = { id, call -> followed += id to call },
        giveUp = { gaveUp++ },
        now = { 42_000L },
    )

    @Test
    fun noWatchMovesTheCallFromThePhone() = runTest {
        assertEquals(HandoffOutcome.NO_WATCH, handoff(TakeLink(node = null)).moveToWatch(take))
        assertEquals(1, fallbacks)
        assertEquals(HandoffOutcome.NO_WATCH, handoff(TakeLink(fail = true)).moveToWatch(take))
        assertEquals(2, fallbacks)
    }

    @Test
    fun anAnswerWithinTheTimeoutMeansTheWatchIsPulling() = runTest {
        val link = TakeLink()
        val job = async { handoff(link).moveToWatch(take) }
        runCurrent()
        assertEquals(listOf("w1" to WatchPaths.CALL_TAKE), link.sent)
        // Stamped, so a watch that gets it after the phone stopped waiting does not pull it as well.
        assertEquals(42_000L, WatchCallTake.fromBytes(link.bytes.single())?.sentAtMillis)
        advanceTimeBy(1_000)
        results.emit(WatchCallTakeResult(true, null, null))
        runCurrent()
        results.emit(WatchCallTakeResult(true, "m-1", null, "c1"))
        assertEquals(HandoffOutcome.WATCH_PULLING, job.await())
        assertEquals(0, fallbacks)
        assertEquals(listOf("m-1" to "c1"), followed)
        assertEquals(0, gaveUp)
    }

    @Test
    fun silenceFallsBackOnceAndALateAnswerIsIgnored() = runTest {
        val job = async { handoff(TakeLink()).moveToWatch(take) }
        runCurrent()
        advanceTimeBy(WatchCallHandoff.ACK_TIMEOUT_MS + 1)
        assertEquals(HandoffOutcome.NO_ANSWER, job.await())
        results.emit(WatchCallTakeResult(true, "m-late", null, "c1"))
        runCurrent()
        assertEquals(1, fallbacks)
        assertEquals(emptyList<Pair<String, String?>>(), followed)
    }

    @Test
    fun aWatchThatIsNotSetUpFallsBack() = runTest {
        val job = async { handoff(TakeLink()).moveToWatch(take) }
        runCurrent()
        results.emit(WatchCallTakeResult(false, null, WatchCallTakeResult.NOT_READY))
        assertEquals(HandoffOutcome.REFUSED, job.await())
        assertEquals(1, fallbacks)
    }

    @Test
    fun aMoveThatFailsOnTheWatchFallsBack() = runTest {
        val job = async { handoff(TakeLink()).moveToWatch(take) }
        runCurrent()
        results.emit(WatchCallTakeResult(true, null, null))
        runCurrent()
        results.emit(WatchCallTakeResult(false, null, "notmovable"))
        assertEquals(HandoffOutcome.REFUSED, job.await())
        assertEquals(1, fallbacks)
        assertEquals(0, gaveUp)
    }

    @Test
    fun noWordFromTheWatchAfterItsAckGivesUpTheMovingState() = runTest {
        val job = async { handoff(TakeLink()).moveToWatch(take) }
        runCurrent()
        results.emit(WatchCallTakeResult(true, null, null))
        runCurrent()
        advanceTimeBy(WatchCallHandoff.RESULT_TIMEOUT_MS + 1)
        assertEquals(HandoffOutcome.NO_RESULT, job.await())
        assertEquals(1, gaveUp)
        assertEquals(0, fallbacks)
    }

    @Test
    fun anOkResultWithoutAMoveIdGivesUpTheMovingState() = runTest {
        val job = async { handoff(TakeLink()).moveToWatch(take) }
        runCurrent()
        results.emit(WatchCallTakeResult(true, null, null))
        runCurrent()
        results.emit(WatchCallTakeResult(true, null, null))
        assertEquals(HandoffOutcome.NO_RESULT, job.await())
        assertEquals(1, gaveUp)
        assertEquals(0, fallbacks)
    }

    @Test
    fun aBusyWatchKeepsTheCallOnThePhone() = runTest {
        // Moving it there anyway would only ring the busy watch: a fake missed call.
        val job = async { handoff(TakeLink()).moveToWatch(take) }
        runCurrent()
        results.emit(WatchCallTakeResult(false, null, WatchCallTakeResult.BUSY))
        assertEquals(HandoffOutcome.WATCH_BUSY, job.await())
        assertEquals(0, fallbacks)
        assertEquals(1, gaveUp)
    }

    @Test
    fun aWatchThatTurnsOutBusyAfterItsAckKeepsTheCallOnThePhone() = runTest {
        val job = async { handoff(TakeLink()).moveToWatch(take) }
        runCurrent()
        results.emit(WatchCallTakeResult(true, null, null))
        runCurrent()
        results.emit(WatchCallTakeResult(false, null, WatchCallTakeResult.BUSY))
        assertEquals(HandoffOutcome.WATCH_BUSY, job.await())
        assertEquals(0, fallbacks)
        assertEquals(1, gaveUp)
    }

    @Test
    fun theWatchTargetIsFoundByNameOrKind() {
        val phone = MoveDevice("r-p", "Pixel 9 Pro", null, null, online = true)
        val watch = MoveDevice("r-w", "Wear OS watch", null, null, online = true)
        val desk = MoveDevice("r-d", "Desk phone", "Yealink", null, online = true)
        assertEquals(watch, WatchCallHandoff.watchTarget(listOf(phone, watch, desk), "Pixel Watch 3"))
        val named = MoveDevice("r-n", "Pixel Watch 3", null, null, online = true)
        assertEquals(named, WatchCallHandoff.watchTarget(listOf(phone, named, watch), "Pixel Watch 3"))
        assertNull(WatchCallHandoff.watchTarget(listOf(phone, desk), null))
        assertNull(WatchCallHandoff.watchTarget(listOf(watch.copy(online = false)), null))
    }
}
