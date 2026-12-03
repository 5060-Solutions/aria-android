package com.solutions5060.aria.originate

import com.solutions5060.aria.move.MoveDevice
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginateReferTest {

    private val marker = OriginatePush("5b1f0c1e-0000-4000-8000-000000000001", "+15550100")

    // --- parsing the gateway's /status reply ---

    @Test
    fun readsTheReferFromAnActiveStatus() {
        val s = GatewayCallStatus.parse("""{"status":"active","originate_refer":{"id":"${marker.id}","to":"+15550100"}}""")
        assertEquals("active", s.status)
        assertEquals(marker, s.refer)
    }

    @Test
    fun readsTheReferKeptOnAnEndedStatus() {
        val s = GatewayCallStatus.parse(
            """{"status":"ended","reason":"bye_from_remote","ended_at":"x","originate_refer":{"id":"${marker.id}","to":"+15550100"}}""",
        )
        assertEquals("ended", s.status)
        assertEquals(marker, s.refer)
    }

    @Test
    fun noReferFieldMeansNoRefer() {
        assertNull(GatewayCallStatus.parse("""{"status":"active"}""").refer)
    }

    @Test
    fun aReferWithMissingOrUnusableFieldsIsNoRefer() {
        assertNull(GatewayCallStatus.parse("""{"status":"active","originate_refer":{"id":"a"}}""").refer)
        assertNull(GatewayCallStatus.parse("""{"status":"active","originate_refer":{"to":"5"}}""").refer)
        assertNull(GatewayCallStatus.parse("""{"status":"active","originate_refer":"x"}""").refer)
        assertNull(GatewayCallStatus.parse("""{"status":"active","originate_refer":{"id":"a","to":"sip:x@y"}}""").refer)
    }

    @Test(expected = IllegalArgumentException::class)
    fun unreadableJsonIsAnError() {
        GatewayCallStatus.parse("<html>")
    }

    // --- the watcher ---

    private fun statusOf(status: String, refer: OriginatePush? = null) = GatewayCallStatus(status, refer)

    private fun watcher(
        handled: HandledOriginateIds = InMemoryHandledOriginateIds(),
        pauses: MutableList<Long> = mutableListOf(),
        fetch: suspend () -> GatewayCallStatus,
    ) = OriginateReferWatcher(fetch = fetch, handled = handled, pause = { pauses += it })

    @Test
    fun dialsTheTargetOnceTheReferAppears() = runTest {
        val replies = mutableListOf(statusOf("active"), statusOf("active"), statusOf("active", marker))
        val pauses = mutableListOf<Long>()
        val out = watcher(pauses = pauses) { replies.removeAt(0) }.await(marker)
        assertEquals(ReferOutcome.Dial("+15550100"), out)
        assertEquals(listOf(500L, 500L), pauses)
    }

    @Test
    fun theReferOnAnEndedStatusStillDials() = runTest {
        val out = watcher { statusOf("ended", marker) }.await(marker)
        assertEquals(ReferOutcome.Dial("+15550100"), out)
    }

    @Test
    fun neverDialsWithoutAReferAndGivesUpAfterAboutFifteenSeconds() = runTest {
        val pauses = mutableListOf<Long>()
        var polls = 0
        val out = watcher(pauses = pauses) { polls++; statusOf("active") }.await(marker)
        assertEquals(ReferOutcome.NotPlaced, out)
        assertEquals(30, polls)
        assertEquals(15_000L, pauses.sum())
    }

    @Test
    fun anEndedStatusWithoutAReferEndsTheWaitAtOnce() = runTest {
        var polls = 0
        val out = watcher { polls++; statusOf("ended") }.await(marker)
        assertEquals(ReferOutcome.NotPlaced, out)
        assertEquals(1, polls)
    }

    @Test
    fun aFailedPollIsRetriedAndStillDialsWhenTheReferComes() = runTest {
        val replies = mutableListOf<Any>(java.io.IOException("x"), statusOf("active", marker))
        val out = watcher { replies.removeAt(0).let { if (it is Exception) throw it else it as GatewayCallStatus } }.await(marker)
        assertEquals(ReferOutcome.Dial("+15550100"), out)
    }

    @Test
    fun aReferForAnotherIdOrNumberIsRefused() = runTest {
        assertEquals(
            ReferOutcome.Mismatch,
            watcher { statusOf("active", OriginatePush("other", "+15550100")) }.await(marker),
        )
        assertEquals(
            ReferOutcome.Mismatch,
            watcher { statusOf("active", OriginatePush(marker.id, "+15550199")) }.await(marker),
        )
    }

    @Test
    fun dialsAtMostOncePerId() = runTest {
        val handled = InMemoryHandledOriginateIds()
        assertEquals(ReferOutcome.Dial("+15550100"), watcher(handled) { statusOf("active", marker) }.await(marker))
        assertEquals(ReferOutcome.AlreadyHandled, watcher(handled) { statusOf("ended", marker) }.await(marker))
    }

    @Test
    fun aMismatchDoesNotUseUpTheId() = runTest {
        val handled = InMemoryHandledOriginateIds()
        watcher(handled) { statusOf("active", OriginatePush(marker.id, "+15550199")) }.await(marker)
        assertEquals(ReferOutcome.Dial("+15550100"), watcher(handled) { statusOf("active", marker) }.await(marker))
    }

    @Test
    fun anEmergencyTargetIsNeverDialed() = runTest {
        val w = OriginateReferWatcher(
            fetch = { statusOf("active", OriginatePush(marker.id, "911")) },
            handled = InMemoryHandledOriginateIds(),
            pause = {},
            isEmergency = { it == "911" },
        )
        assertEquals(ReferOutcome.Refused, w.await(OriginatePush(marker.id, "911")))
    }

    @Test
    fun handledIdsAreCappedButKeepTheNewest() {
        val h = InMemoryHandledOriginateIds(limit = 2)
        assertTrue(h.markIfNew("a")); assertTrue(h.markIfNew("b")); assertTrue(h.markIfNew("c"))
        assertFalse(h.markIfNew("c"))
        assertTrue(h.markIfNew("a"))
    }

    @Test
    fun handledIdsSurviveARestartThroughPersist() {
        var saved = emptyList<String>()
        val first = InMemoryHandledOriginateIds(persist = { saved = it })
        assertTrue(first.markIfNew("x"))
        val second = InMemoryHandledOriginateIds(initial = saved)
        assertFalse(second.markIfNew("x"))
    }

    // --- the gateway request ---

    @Test
    fun fetchesTheStatusWithTheGatewayToken() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"status":"active","originate_refer":{"id":"${marker.id}","to":"+15550100"}}"""))
            server.start()
            val api = GatewayStatusApi(baseUrl = server.url("/").toString().trimEnd('/'), token = { "tok" })
            val s = api.fetch("call-token")
            assertEquals(marker, s.refer)
            val req = server.takeRequest()
            assertEquals("GET", req.method)
            assertEquals("/v1/calls/call-token/status", req.path)
            assertEquals("Bearer tok", req.getHeader("Authorization"))
        }
    }

    @Test(expected = java.io.IOException::class)
    fun aNon200StatusIsAFailedPoll() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            server.start()
            GatewayStatusApi(server.url("/").toString().trimEnd('/'), { "tok" }).fetch("t")
        }
    }

    // --- requesting side hint ---

    private fun device(label: String, ua: String? = null) = MoveDevice("r", label, ua, null, true, canPlaceCalls = true)

    @Test
    fun aPhoneIsToldToAnswerOnItWhileItRings() {
        val phone = device("Josh's iPhone")
        assertTrue(OriginateHint.answerOnPhone(phone, null))
        assertTrue(OriginateHint.answerOnPhone(phone, OriginateStatus.PENDING))
        assertTrue(OriginateHint.answerOnPhone(phone, OriginateStatus.RINGING))
        assertFalse(OriginateHint.answerOnPhone(phone, OriginateStatus.CONNECTED))
        assertTrue(OriginateHint.answerOnPhone(device("Pixel", "Aria Android/0.9"), OriginateStatus.RINGING))
        assertFalse(OriginateHint.answerOnPhone(device("Desk phone"), OriginateStatus.RINGING))
        assertFalse(OriginateHint.answerOnPhone(device("Aria on Mac"), OriginateStatus.RINGING))
    }

    @Test
    fun theOriginateLegIsNeverRecordedInHistory() {
        assertFalse(OriginateCall.recordsHistory(originated = true))
        assertTrue(OriginateCall.recordsHistory(originated = false))
    }
}
