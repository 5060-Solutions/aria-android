package com.solutions5060.aria.move

import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.MobileException

class MoveHereFlowTest {

    /** Records what "Move here" did, in order. */
    private class Script(vararg pulls: PullResult, private val apiError: Exception? = null) {
        private val queue = ArrayDeque(pulls.toList())
        val steps = mutableListOf<String>()

        fun flow() = MoveHereFlow(
            pull = { steps += "pull"; queue.removeFirst() },
            apiMove = { steps += "api move"; apiError?.let { throw it } },
            sleep = { steps += "wait $it" },
            messageFor = { e -> MoveMessage.forHttp((e as? PbxApiClient.HttpException)?.code) },
        )
    }

    @Test
    fun aPullThatConnectsIsTheWholeMove() = runTest {
        val s = Script(PullResult.Connected)
        assertEquals(MoveHereOutcome.Pulled, s.flow().run())
        // No API move, no retry, and nothing else (no sound of the app's own: the core plays the chirp).
        assertEquals(listOf("pull"), s.steps)
    }

    @Test
    fun nothingToPullFallsBackToTheApiMove() = runTest {
        val s = Script(PullResult.NothingToPull)
        assertEquals(MoveHereOutcome.ApiMoveRequested, s.flow().run())
        assertEquals(listOf("pull", "api move"), s.steps)
    }

    @Test
    fun aFallbackTheApiRefusesSaysWhy() = runTest {
        val s = Script(PullResult.NothingToPull, apiError = PbxApiClient.HttpException(404, "call_not_found"))
        assertEquals(MoveHereOutcome.Failed(MoveMessage.NOT_FOUND), s.flow().run())
    }

    @Test
    fun aBusyCallIsTriedOnceMoreAfterASecond() = runTest {
        val s = Script(PullResult.Busy, PullResult.Connected)
        assertEquals(MoveHereOutcome.Pulled, s.flow().run())
        assertEquals(listOf("pull", "wait ${MoveHereFlow.RETRY_MS}", "pull"), s.steps)
        assertEquals(1_000L, MoveHereFlow.RETRY_MS)
    }

    @Test
    fun aCallStillBusyIsExplainedNotRetriedForever() = runTest {
        val s = Script(PullResult.Busy, PullResult.Busy)
        assertEquals(MoveHereOutcome.Busy, s.flow().run())
        assertEquals(listOf("pull", "wait 1000", "pull"), s.steps)
    }

    @Test
    fun aRetryThatFindsNothingToPullFallsBack() = runTest {
        val s = Script(PullResult.Busy, PullResult.NothingToPull)
        assertEquals(MoveHereOutcome.ApiMoveRequested, s.flow().run())
        assertEquals(listOf("pull", "wait 1000", "pull", "api move"), s.steps)
    }

    @Test
    fun otherFailuresShowAnErrorWithoutTheApiMove() = runTest {
        val s = Script(PullResult.Failed(MobileException.CallFailed("SIP 403")))
        assertEquals(MoveHereOutcome.Failed(MoveMessage.FAILED), s.flow().run())
        assertEquals(listOf("pull"), s.steps)
    }

    @Test
    fun aPullTheUserHungUpSaysNothing() = runTest {
        assertEquals(MoveHereOutcome.Canceled, Script(PullResult.Canceled).flow().run())
    }

    @Test
    fun theCoresRefusalsAreClassified() {
        assertEquals(PullResult.NothingToPull, MoveHereFlow.classify(MobileException.NothingToPull("SIP 404")))
        assertEquals(PullResult.Busy, MoveHereFlow.classify(MobileException.PullBusy("SIP 491")))
        // A malformed id or a call limit here: an API move would not do better.
        assertTrue(MoveHereFlow.classify(MobileException.InvalidState("bad id")) is PullResult.Failed)
        assertEquals(PullResult.Canceled, MoveHereFlow.classify(MobileException.Cancelled("hung up")))
        assertTrue(MoveHereFlow.classify(MobileException.CallFailed("SIP 403")) is PullResult.Failed)
        assertTrue(MoveHereFlow.classify(MobileException.NetworkException("down")) is PullResult.Failed)
    }

    @Test
    fun busyHasItsOwnMessage() {
        assertTrue(MoveMessage.BUSY in MoveMessage.entries)
    }
}
