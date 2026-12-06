package com.solutions5060.aria.watch

import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WatchConnectedReporterTest {
    private val server = MockWebServer()

    @Before fun startServer() = server.start()

    @After fun stopServer() = server.shutdown()

    @Test fun bodyHasOnlyWatchConnected() {
        assertEquals(
            """{"watch_connected":{"device_id":"w1","connected":true}}""",
            WatchConnectedReporter.body("w1", true),
        )
    }

    @Test fun bodyCarriesAgeOnlyWhenGivenAndRefusesTooOld() {
        assertEquals(
            """{"watch_connected":{"device_id":"w1","connected":false,"age_secs":120}}""",
            WatchConnectedReporter.body("w1", false, 120),
        )
        assertThrows(IllegalArgumentException::class.java) { WatchConnectedReporter.body("w1", true, 121) }
        assertThrows(IllegalArgumentException::class.java) { WatchConnectedReporter.body("w1", true, -1) }
    }

    private fun due(
        connected: Boolean,
        last: Boolean?,
        at: Long? = null,
        now: Long = 0,
        paired: Boolean = true,
        id: String? = "w1",
    ) = WatchConnectedReporter.shouldReport(paired, id, connected, last, at, now)

    @Test fun reportsOnChangeAndWhenFirstConnected() {
        assertTrue(due(connected = true, last = null))
        assertTrue(due(connected = false, last = true, at = 0, now = 1))
        assertTrue(due(connected = true, last = false, at = 0, now = 1))
        assertFalse(due(connected = false, last = null))
        assertFalse(due(connected = false, last = false, at = 0, now = 10 * 60_000L))
    }

    @Test fun reReportsAfterThirtySecondsNotBefore() {
        assertFalse(due(connected = true, last = true, at = 0, now = 30_000L - 1))
        assertTrue(due(connected = true, last = true, at = 0, now = 30_000L))
    }

    @Test fun intervalIsThirtySecondsAndWithinTheBelievedWindow() {
        assertEquals(30_000L, WatchConnectedReporter.INTERVAL_MILLIS)
        assertEquals(120, WatchConnectedReporter.MAX_AGE_SECS)
    }

    @Test fun neverReportsWithoutAPairedWatchAndItsId() {
        assertFalse(due(connected = true, last = null, paired = false))
        assertFalse(due(connected = true, last = null, id = null))
        assertFalse(due(connected = true, last = null, id = ""))
        assertFalse(due(connected = false, last = true, paired = false))
    }

    @Test fun postsToTheProximityRouteWithTheEncodedSipInstance() {
        server.enqueue(MockResponse().setBody("{}"))
        val urn = "urn:uuid:00000000-0000-4000-8000-000000000001"
        PbxApiClient(server.url("/").toString().trimEnd('/'))
            .reportProximity("jwt", "<sip:$urn>", WatchConnectedReporter.body("w1", true))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/me/devices/current/proximity?sip_instance=${java.net.URLEncoder.encode("<sip:$urn>", "UTF-8")}", request.path)
        assertEquals("""{"watch_connected":{"device_id":"w1","connected":true}}""", request.body.readUtf8())
    }

    @Test fun cancellingAStalledReportReturnsPromptlyInsteadOfWaitingForTheTimeout() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val client = PbxApiClient(server.url("/").toString().trimEnd('/'))
        val job = launch(Dispatchers.IO) {
            client.reportProximityCancellable("jwt", "<sip:urn:uuid:1>", WatchConnectedReporter.body("w1", true))
        }
        assertTrue(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS) != null)
        // The client's read timeout is 15 s; a cancel must not wait for it.
        withTimeout(3_000) { job.cancelAndJoin() }
        assertTrue(job.isCancelled)
    }

    @Test fun theCancellableReportThrowsTheHttpStatus() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(422).setBody("{}"))
        val client = PbxApiClient(server.url("/").toString().trimEnd('/'))
        val e = runCatching {
            client.reportProximityCancellable("jwt", "<sip:urn:uuid:1>", WatchConnectedReporter.body("w1", true))
        }.exceptionOrNull()
        assertEquals(422, (e as PbxApiClient.HttpException).code)
    }

    private class FakeAuth(var jwt: String?) : PbxAuth {
        var relogins = 0
        override fun savedJwt() = jwt
        override fun relogin(): String { relogins++; jwt = "fresh"; return "fresh" }
        override fun extensionId() = "e"
        override fun tenantId(): String? = null
    }

    @Test fun theReportNeverSignsInAgainOnA401() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        val auth = FakeAuth("old")
        val client = PbxApiClient(server.url("/").toString().trimEnd('/'))
        val e = runCatching { WatchConnectedReporter.send(auth, client, "<sip:urn:uuid:1>", WatchConnectedReporter.body("w1", true)) }.exceptionOrNull()
        assertEquals(401, (e as PbxApiClient.HttpException).code)
        assertEquals(0, auth.relogins)
        assertEquals("old", auth.jwt)
        assertEquals(1, server.requestCount)
    }

    @Test fun withoutASavedTokenTheReportFailsWith401AndSendsNothing() = runBlocking {
        val auth = FakeAuth(null)
        val client = PbxApiClient(server.url("/").toString().trimEnd('/'))
        val e = runCatching { WatchConnectedReporter.send(auth, client, "<sip:urn:uuid:1>", WatchConnectedReporter.body("w1", true)) }.exceptionOrNull()
        assertEquals(401, (e as PbxApiClient.HttpException).code)
        assertEquals(0, auth.relogins)
        assertEquals(0, server.requestCount)
        assertEquals(null, auth.jwt)
    }
}
