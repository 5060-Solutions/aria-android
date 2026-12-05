package com.solutions5060.aria.watch

import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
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

    @Test fun reReportsAfterFourMinutesNotBefore() {
        assertFalse(due(connected = true, last = true, at = 0, now = 4 * 60_000L - 1))
        assertTrue(due(connected = true, last = true, at = 0, now = 4 * 60_000L))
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
}

private class FakeStore(
    override var generation: Long = 1,
    override var deviceId: String? = "w1",
    override var paired: Boolean = true,
    override var watchName: String? = "Watch",
) : WatchPairingStore

@OptIn(ExperimentalCoroutinesApi::class)
class WatchConnectedSyncTest {
    private class Rig(val test: TestScope, val store: FakeStore = FakeStore()) {
        val bodies = mutableListOf<String>()
        val logs = mutableListOf<String>()
        var failWith: Exception? = null
        val sync = WatchConnectedSync(
            store,
            test.backgroundScope,
            { test.testScheduler.currentTime },
            { _, body -> failWith?.let { throw it }; bodies += body },
            { logs += it },
        )
    }

    private val on = """{"watch_connected":{"device_id":"w1","connected":true}}"""
    private val off = """{"watch_connected":{"device_id":"w1","connected":false}}"""

    @Test fun reportsLinkChangesAndRepeatsEveryFourMinutes() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        assertEquals(listOf(on), rig.bodies)
        advanceTimeBy(4 * 60_000L - 1)
        runCurrent()
        assertEquals(1, rig.bodies.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(on, on), rig.bodies)
        rig.sync.onLink(false)
        assertEquals(listOf(on, on, off), rig.bodies)
        advanceTimeBy(20 * 60_000L)
        runCurrent()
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
        advanceTimeBy(9 * 60_000L)
        runCurrent()
        assertEquals(1, rig.logs.size)
        rig.failWith = null
        rig.sync.onLink(true)
        assertEquals(listOf(on), rig.bodies)
    }

    @Test fun networkErrorRetriesOnTheNextTick() = runTest {
        val rig = Rig(this)
        rig.failWith = java.io.IOException("down")
        rig.sync.onLink(true)
        rig.failWith = null
        advanceTimeBy(4 * 60_000L)
        runCurrent()
        assertEquals(listOf(on), rig.bodies)
    }

    @Test fun unpairingReportsNotConnectedOnceAndStopsTheCadence() = runTest {
        val rig = Rig(this)
        rig.sync.onLink(true)
        rig.sync.onUnpaired("w1")
        assertEquals(listOf(on, off), rig.bodies)
        rig.store.paired = false
        advanceTimeBy(20 * 60_000L)
        runCurrent()
        assertEquals(2, rig.bodies.size)
    }
}
