package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WatchMoveTest {
    private val pbx = MockWebServer()

    @Before fun setUp() = pbx.start()

    @After fun tearDown() = pbx.shutdown()

    private val auth = object : PbxAuth {
        override fun savedJwt() = "jwt"
        override fun relogin() = "jwt"
        override fun extensionId() = "e1"
        override fun tenantId() = "t1"
    }

    private var paused = 0L

    private fun move(own: String? = "r-w", timeoutMillis: Long = 30_000L) = WatchMove(
        client = { PbxApiClient(pbx.url("").toString().trimEnd('/')) },
        auth = auth,
        sipInstance = { "urn:uuid:watch" },
        ownRegistrationId = { own },
        pause = { paused += it },
        pollMillis = 2_000L,
        timeoutMillis = timeoutMillis,
    )

    private val pixel = MoveDevice("r-p", "Pixel 9", null, null, online = true)

    private val ownCall = """[{"id":"c1","state":"active","remote":{"number":"+13035550100"},
        "device":{"registration_id":"r-w","label":"Watch"},"sip_call_id":"sip-1"}]"""

    @Test
    fun targetsExcludeTheWatch() = runBlocking {
        pbx.enqueue(
            MockResponse().setBody(
                """[{"registration_id":"r-w","label":"Watch","online":true},
                {"registration_id":"r-p","label":"Pixel 9","online":true},
                {"registration_id":"r-d","label":"Desk","online":false}]""",
            ),
        )
        assertEquals(listOf("r-p"), move().targets().map { it.registrationId })
        assertEquals("/api/v1/me/devices?sip_instance=urn%3Auuid%3Awatch", pbx.takeRequest().path)
    }

    @Test
    fun movesAndFollowsUntilMoved() = runBlocking {
        pbx.enqueue(MockResponse().setBody(ownCall))
        pbx.enqueue(MockResponse().setResponseCode(202).setBody("""{"move_id":"m1"}"""))
        pbx.enqueue(MockResponse().setBody("""{"status":"ringing"}"""))
        pbx.enqueue(MockResponse().setBody("""{"status":"moved"}"""))
        assertEquals(MoveOutcome.Moved("Pixel 9"), move().move("+13035550100", null, pixel))
        assertEquals("/api/v1/me/calls/active", pbx.takeRequest().path)
        val post = pbx.takeRequest()
        assertEquals("/api/v1/me/calls/c1/move", post.path)
        assertEquals("""{"to_registration_id":"r-p"}""", post.body.readUtf8())
        assertEquals("/api/v1/me/moves/m1", pbx.takeRequest().path)
    }

    @Test
    fun refusedMoveIsExplained() = runBlocking {
        pbx.enqueue(MockResponse().setBody(ownCall))
        pbx.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"call is being transferred"}"""))
        assertEquals(MoveOutcome.NotMovable, move().move("+13035550100", null, pixel))
    }

    @Test
    fun offlineTargetIsExplained() = runBlocking {
        pbx.enqueue(MockResponse().setBody(ownCall))
        pbx.enqueue(MockResponse().setResponseCode(422).setBody("""{"error":"device offline"}"""))
        assertEquals(MoveOutcome.TargetUnavailable, move().move("+13035550100", null, pixel))
    }

    @Test
    fun noMatchingServerCall() = runBlocking {
        pbx.enqueue(MockResponse().setBody("[]"))
        assertEquals(MoveOutcome.NotFound, move().move("+13035550100", null, pixel))
        assertEquals(1, pbx.requestCount)
    }

    @Test
    fun failedMoveCarriesDetail() = runBlocking {
        pbx.enqueue(MockResponse().setBody(ownCall))
        pbx.enqueue(MockResponse().setResponseCode(202).setBody("""{"move_id":"m1"}"""))
        pbx.enqueue(MockResponse().setBody("""{"status":"failed","detail":"No answer"}"""))
        assertEquals(MoveOutcome.Failed("No answer"), move().move("+13035550100", null, pixel))
    }

    @Test
    fun timeoutIsFailed() = runBlocking {
        pbx.enqueue(MockResponse().setBody(ownCall))
        pbx.enqueue(MockResponse().setResponseCode(202).setBody("""{"move_id":"m1"}"""))
        repeat(10) { pbx.enqueue(MockResponse().setBody("""{"status":"ringing"}""")) }
        assertEquals(MoveOutcome.Failed(null), move(timeoutMillis = 6_000L).move("+13035550100", null, pixel))
        // Polled every 2 s until the 6 s were up, and no further.
        assertEquals(6_000L, paused)
    }

    @Test
    fun matchesBySipCallIdWhenTheRegistrationIsUnknown() = runBlocking {
        pbx.enqueue(MockResponse().setBody(ownCall))
        pbx.enqueue(MockResponse().setResponseCode(202).setBody("""{"move_id":"m1"}"""))
        pbx.enqueue(MockResponse().setBody("""{"status":"moved"}"""))
        assertEquals(MoveOutcome.Moved("Pixel 9"), move(own = null).move("+19995550000", "sip-1", pixel))
    }

    private val phoneCall = """[{"id":"c7","state":"active","remote":{"number":"+13035550142"},
        "started_at":"2026-12-11T10:00:00Z","device":{"registration_id":"r-p","label":"Pixel 9 Pro"}}]"""

    @Test
    fun pullHereFindsThePhonesCallByNumberAndMovesItToTheWatch() = runBlocking {
        pbx.enqueue(MockResponse().setBody(phoneCall))
        pbx.enqueue(MockResponse().setResponseCode(202).setBody("""{"move_id":"m-5"}"""))
        val outcome = move().pullHere("3035550142", callId = null)
        assertEquals(PullOutcome.Requested("m-5", "c7", 1_796_983_200_000L), outcome)
        assertEquals("/api/v1/me/calls/active", pbx.takeRequest().path)
        val post = pbx.takeRequest()
        assertEquals("/api/v1/me/calls/c7/move", post.path)
        assertTrue(post.body.readUtf8().contains("r-w"))
    }

    @Test
    fun pullHereNeverMovesTheWatchsOwnCall() = runBlocking {
        pbx.enqueue(MockResponse().setBody(ownCall))
        assertEquals(PullOutcome.NotFound, move().pullHere("+13035550100", callId = "c1"))
    }

    @Test
    fun pullHereWithoutARegistrationFails() = runBlocking {
        assertEquals(PullOutcome.Failed("no_registration"), move(own = null).pullHere("+13035550142", null))
    }

    @Test
    fun pullHereMapsRefusals() = runBlocking {
        pbx.enqueue(MockResponse().setBody(phoneCall))
        pbx.enqueue(MockResponse().setResponseCode(409))
        assertEquals(PullOutcome.NotMovable, move().pullHere("+13035550142", "c7"))
        pbx.enqueue(MockResponse().setBody(phoneCall))
        pbx.enqueue(MockResponse().setResponseCode(500))
        assertEquals(PullOutcome.Failed(null), move().pullHere("+13035550142", "c7"))
    }
}
