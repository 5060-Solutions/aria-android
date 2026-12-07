package com.solutions5060.aria.pbx

import com.solutions5060.aria.service.PbxApiClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

private class FakeRemovalStore : PendingRemovalStore {
    val records = mutableMapOf<String, PendingRemoval>()
    override fun save(removal: PendingRemoval) {
        records[removal.deviceId] = removal
    }
    override fun get(deviceId: String): PendingRemoval? = records[deviceId]
    override fun clear(deviceId: String) {
        records.remove(deviceId)
    }
}

class DeviceRemovalStatusTest {
    @Test fun doneAnswers() {
        assertEquals(DeviceRemoval.DONE, DeviceRemoval.fromStatus(204))
        assertEquals(DeviceRemoval.DONE, DeviceRemoval.fromStatus(200))
        assertEquals(DeviceRemoval.DONE, DeviceRemoval.fromStatus(404))
    }

    @Test fun serverTroubleIsRetried() {
        assertEquals(DeviceRemoval.RETRY, DeviceRemoval.fromStatus(502))
        assertEquals(DeviceRemoval.RETRY, DeviceRemoval.fromStatus(503))
        assertEquals(DeviceRemoval.RETRY, DeviceRemoval.fromStatus(500))
    }

    @Test fun otherClientErrorsGiveUp() {
        assertEquals(DeviceRemoval.GIVE_UP, DeviceRemoval.fromStatus(400))
        assertEquals(DeviceRemoval.GIVE_UP, DeviceRemoval.fromStatus(422))
        assertEquals(DeviceRemoval.GIVE_UP, DeviceRemoval.fromStatus(403))
    }

    @Test fun unauthorizedIsItsOwnAnswer() {
        assertEquals(DeviceRemoval.UNAUTHORIZED, DeviceRemoval.fromStatus(401))
    }

    @Test fun networkErrorsAreRetried() {
        assertEquals(DeviceRemoval.RETRY, DeviceRemoval.fromFailure(IOException("no route")))
    }

    @Test fun anHttpFailureUsesItsStatus() {
        assertEquals(DeviceRemoval.RETRY, DeviceRemoval.fromFailure(PbxApiClient.HttpException(502, "x")))
        assertEquals(DeviceRemoval.GIVE_UP, DeviceRemoval.fromFailure(PbxApiClient.HttpException(422, "x")))
    }

    @Test fun anythingElseGivesUp() {
        assertEquals(DeviceRemoval.GIVE_UP, DeviceRemoval.fromFailure(IllegalStateException("bad url")))
    }
}

class RemoveDeviceRequestTest {
    private val pbx = MockWebServer()

    @Before fun setUp() = pbx.start()

    @After fun tearDown() = pbx.shutdown()

    @Test fun postsTheDeviceIdWithTheJwt() {
        pbx.enqueue(MockResponse().setResponseCode(204))
        val client = PbxApiClient(pbx.url("").toString().trimEnd('/'))
        assertEquals(DeviceRemoval.DONE, client.removeDevice("tok", "dev-1").outcome)
        val request = pbx.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/devices/unregister", request.path)
        assertEquals("Bearer tok", request.getHeader("Authorization"))
        assertEquals("dev-1", JSONObject(request.body.readUtf8()).getString("device_id"))
    }

    @Test fun mapsTheAnswer() {
        val client = PbxApiClient(pbx.url("").toString().trimEnd('/'))
        for ((code, expected) in listOf(
            404 to DeviceRemoval.DONE,
            502 to DeviceRemoval.RETRY,
            422 to DeviceRemoval.GIVE_UP,
            401 to DeviceRemoval.UNAUTHORIZED,
        )) {
            pbx.enqueue(MockResponse().setResponseCode(code))
            assertEquals("status $code", expected, client.removeDevice("tok", "dev-1").outcome)
        }
    }

    @Test fun anUnreachableServerIsRetried() {
        val client = PbxApiClient(pbx.url("").toString().trimEnd('/'))
        pbx.shutdown()
        val answer = client.removeDevice("tok", "dev-1")
        assertEquals(DeviceRemoval.RETRY, answer.outcome)
        assertTrue(answer.detail!!.contains("Exception"))
    }

    @Test fun theAnswerNamesTheStatusForTheLog() {
        val client = PbxApiClient(pbx.url("").toString().trimEnd('/'))
        pbx.enqueue(MockResponse().setResponseCode(422))
        assertEquals("HTTP 422", client.removeDevice("tok", "dev-1").detail)
    }
}

class PendingRemovalJsonTest {
    @Test fun theAccountSurvivesTheRoundTrip() {
        val removal = PendingRemoval("https://pbx.example.com", "dev-1", "jwt-x", account = "https://pbx.example.com|acme|101")
        assertEquals(removal, PendingRemoval.fromJson(removal.toJson()))
    }

    @Test fun aRecordWithoutAnAccountStillParses() {
        val parsed = PendingRemoval.fromJson("""{"api_url":"u","device_id":"d","jwt":"j"}""")
        assertNull(parsed!!.account)
    }

    @Test fun roundTrips() {
        val removal = PendingRemoval("https://pbx.example.com", "dev-1", "jwt-x")
        assertEquals(removal, PendingRemoval.fromJson(removal.toJson()))
    }

    @Test fun garbageIsNull() {
        assertNull(PendingRemoval.fromJson("not json"))
        assertNull(PendingRemoval.fromJson("""{"api_url":"u"}"""))
    }
}

class RemovalReauthTest {
    private val owned = PendingRemoval("https://pbx.example.com", "dev-1", "jwt-1", account = AccountId.of("https://pbx.example.com", "acme", "101"))
    private var signIns = 0
    private fun provider(current: String?) = RemovalReauth.forAccount({ current }) {
        signIns++
        "jwt-fresh"
    }

    @Test fun theSameAccountSignsIn() {
        assertEquals("jwt-fresh", provider(AccountId.of("https://pbx.example.com", "acme", "101"))(owned))
        assertEquals(1, signIns)
    }

    @Test fun anotherExtensionOnTheSamePbxDoesNot() {
        assertNull(provider(AccountId.of("https://pbx.example.com", "acme", "102"))(owned))
        assertEquals(0, signIns)
    }

    @Test fun anotherTenantDoesNot() {
        assertNull(provider(AccountId.of("https://pbx.example.com", "other", "101"))(owned))
        assertEquals(0, signIns)
    }

    @Test fun anotherPbxDoesNot() {
        assertNull(provider(AccountId.of("https://other.example.com", "acme", "101"))(owned))
        assertEquals(0, signIns)
    }

    @Test fun noAccountSignedInDoesNot() {
        assertNull(provider(null)(owned))
        assertEquals(0, signIns)
    }

    @Test fun aRecordWithoutAnIdentityNeverSignsIn() {
        assertNull(provider(AccountId.of("https://pbx.example.com", "acme", "101"))(owned.copy(account = null)))
        assertEquals(0, signIns)
    }

    @Test fun aMismatchMakesTheWorkerGiveUpAndLog() {
        val store = FakeRemovalStore()
        store.save(owned)
        val logs = mutableListOf<String>()
        val worker = DeviceRemovals(
            store, { },
            attempt = { _, _, _ -> RemovalAnswer(DeviceRemoval.UNAUTHORIZED, "HTTP 401") },
            reauth = provider(AccountId.of("https://pbx.example.com", "acme", "102")),
            log = { logs += it },
        )
        assertTrue(worker.runPending("dev-1", attempt = 2))
        assertNull(store.get("dev-1"))
        assertEquals(listOf("Device removal given up: no account to sign in again (HTTP 401)"), logs)
    }
}

class DeviceRemovalsTest {
    private val store = FakeRemovalStore()
    private val scheduled = mutableListOf<String>()
    private val calls = mutableListOf<String>()
    private val logs = mutableListOf<String>()
    private val answers = ArrayDeque<RemovalAnswer>()
    private var provider: (PendingRemoval) -> String? = { null }
    private val removals = DeviceRemovals(
        store = store,
        scheduler = { scheduled += it },
        attempt = { _, jwt, deviceId ->
            calls += "$deviceId:$jwt"
            answers.removeFirst()
        },
        reauth = { provider(it) },
        log = { logs += it },
    )
    private val record = PendingRemoval("https://pbx.example.com", "dev-1", "jwt-1")

    private fun answer(outcome: DeviceRemoval, detail: String? = null) {
        answers += RemovalAnswer(outcome, detail)
    }

    private fun assertLoggedOnlyTheReason(reason: String) {
        assertEquals(listOf("Device removal given up: $reason"), logs)
        assertFalse(logs.any { it.contains("jwt-") || it.contains("dev-1") })
    }

    @Test fun doneClearsTheRecordAndSchedulesNothing() {
        answer(DeviceRemoval.DONE)
        assertEquals(DeviceRemoval.DONE, removals.request(record))
        assertNull(store.get("dev-1"))
        assertTrue(scheduled.isEmpty())
        assertTrue(logs.isEmpty())
    }

    @Test fun aBadGatewayKeepsTheRecordAndSchedulesARetry() {
        answer(DeviceRemoval.RETRY, "HTTP 502")
        assertEquals(DeviceRemoval.RETRY, removals.request(record))
        assertEquals(record, store.get("dev-1"))
        assertEquals(listOf("dev-1"), scheduled)
        assertTrue(logs.isEmpty())
    }

    @Test fun givingUpClearsTheRecordAndLogsTheStatus() {
        answer(DeviceRemoval.GIVE_UP, "HTTP 422")
        removals.request(record)
        assertNull(store.get("dev-1"))
        assertTrue(scheduled.isEmpty())
        assertLoggedOnlyTheReason("HTTP 422")
    }

    @Test fun unauthorizedWithoutAnAccountGivesUpAndLogsIt() {
        answer(DeviceRemoval.UNAUTHORIZED, "HTTP 401")
        assertEquals(DeviceRemoval.GIVE_UP, removals.request(record))
        assertNull(store.get("dev-1"))
        assertEquals(1, calls.size)
        assertLoggedOnlyTheReason("HTTP 401")
    }

    @Test fun unauthorizedWithAnAccountLogsInOnceAndTriesAgain() {
        answer(DeviceRemoval.UNAUTHORIZED)
        answer(DeviceRemoval.DONE)
        assertEquals(DeviceRemoval.DONE, removals.request(record, signInAgain = { "jwt-2" }))
        assertEquals(listOf("dev-1:jwt-1", "dev-1:jwt-2"), calls)
        assertNull(store.get("dev-1"))
    }

    @Test fun theRenewedJwtIsKeptForARetry() {
        answer(DeviceRemoval.UNAUTHORIZED)
        answer(DeviceRemoval.RETRY)
        removals.request(record, signInAgain = { "jwt-2" })
        assertEquals("jwt-2", store.get("dev-1")!!.jwt)
        assertEquals(listOf("dev-1"), scheduled)
    }

    @Test fun aSecondUnauthorizedGivesUpWithoutAThirdTry() {
        answer(DeviceRemoval.UNAUTHORIZED)
        answer(DeviceRemoval.UNAUTHORIZED, "HTTP 401")
        assertEquals(DeviceRemoval.GIVE_UP, removals.request(record, signInAgain = { "jwt-2" }))
        assertEquals(2, calls.size)
        assertNull(store.get("dev-1"))
        assertLoggedOnlyTheReason("HTTP 401")
    }

    @Test fun aFailedLoginOverTheNetworkIsRetriedLater() {
        answer(DeviceRemoval.UNAUTHORIZED)
        assertEquals(DeviceRemoval.RETRY, removals.request(record, signInAgain = { throw IOException("offline") }))
        assertEquals(record, store.get("dev-1"))
        assertEquals(listOf("dev-1"), scheduled)
        assertTrue(logs.isEmpty())
    }

    @Test fun aRefusedLoginIsLoggedAsTheSignInNotTheRemoval() {
        answer(DeviceRemoval.UNAUTHORIZED)
        assertEquals(
            DeviceRemoval.GIVE_UP,
            removals.request(record, signInAgain = { throw PbxApiClient.HttpException(401, "no") }),
        )
        assertNull(store.get("dev-1"))
        assertLoggedOnlyTheReason("sign-in refused (HTTP 401)")
    }

    @Test fun aSignInThatFailsOddlyIsLoggedByClass() {
        answer(DeviceRemoval.UNAUTHORIZED)
        removals.request(record, signInAgain = { throw IllegalStateException("x") })
        assertLoggedOnlyTheReason("sign-in failed (IllegalStateException)")
    }

    @Test fun anUnexpectedFailureNeverEscapesAndIsLogged() {
        val boom = DeviceRemovals(store, { scheduled += it }, { _, _, _ -> throw IllegalStateException("x") }, log = { logs += it })
        assertEquals(DeviceRemoval.GIVE_UP, boom.request(record))
        assertNull(store.get("dev-1"))
        assertLoggedOnlyTheReason("IllegalStateException")
    }

    @Test fun aFailingStoreOrSchedulerNeverEscapes() {
        val broken = object : PendingRemovalStore {
            override fun save(removal: PendingRemoval) = throw IllegalStateException("keystore")
            override fun get(deviceId: String): PendingRemoval? = null
            override fun clear(deviceId: String) = throw IllegalStateException("keystore")
        }
        val failing = DeviceRemovals(
            broken,
            { throw IllegalStateException("work") },
            { _, _, _ -> RemovalAnswer(DeviceRemoval.RETRY, "HTTP 502") },
            log = { logs += it },
        )
        assertEquals(DeviceRemoval.RETRY, failing.request(record))
        assertEquals(
            listOf("Could not keep the removal: IllegalStateException", "Could not settle the removal: IllegalStateException"),
            logs,
        )
    }

    @Test fun theWorkerFinishesOnDoneAndClears() {
        store.save(record)
        answer(DeviceRemoval.DONE)
        assertTrue(removals.runPending("dev-1", attempt = 0))
        assertNull(store.get("dev-1"))
    }

    @Test fun theWorkerKeepsTheRecordAndAsksForAnotherRunOnRetry() {
        store.save(record)
        answer(DeviceRemoval.RETRY)
        assertFalse(removals.runPending("dev-1", attempt = 0))
        assertEquals(record, store.get("dev-1"))
    }

    @Test fun theWorkerClearsOnGiveUpAndLogsIt() {
        store.save(record)
        answer(DeviceRemoval.GIVE_UP, "HTTP 400")
        assertTrue(removals.runPending("dev-1", attempt = 0))
        assertNull(store.get("dev-1"))
        assertLoggedOnlyTheReason("HTTP 400")
    }

    @Test fun theWorkerStopsAfterTooManyAttemptsAndLogsIt() {
        store.save(record)
        assertTrue(removals.runPending("dev-1", attempt = DeviceRemovals.MAX_ATTEMPTS))
        assertNull(store.get("dev-1"))
        assertTrue(calls.isEmpty())
        assertLoggedOnlyTheReason("max attempts")
    }

    @Test fun theWorkerHasNothingToDoWithoutARecord() {
        assertTrue(removals.runPending("dev-9", attempt = 0))
        assertTrue(calls.isEmpty())
    }

    @Test fun theWorkerSignsInAgainWhenAnAccountExistsAndFinishes() {
        store.save(record)
        answer(DeviceRemoval.UNAUTHORIZED)
        answer(DeviceRemoval.DONE)
        provider = { "jwt-fresh" }
        assertTrue(removals.runPending("dev-1", attempt = 3))
        assertEquals(listOf("dev-1:jwt-1", "dev-1:jwt-fresh"), calls)
        assertNull(store.get("dev-1"))
        assertTrue(logs.isEmpty())
    }

    @Test fun theWorkerKeepsTheFreshJwtWhenThePbxIsStillDown() {
        store.save(record)
        answer(DeviceRemoval.UNAUTHORIZED)
        answer(DeviceRemoval.RETRY)
        provider = { "jwt-fresh" }
        assertFalse(removals.runPending("dev-1", attempt = 3))
        assertEquals("jwt-fresh", store.get("dev-1")!!.jwt)
    }

    @Test fun theWorkerGivesUpAndLogsWhenNoAccountIsLeft() {
        store.save(record)
        answer(DeviceRemoval.UNAUTHORIZED, "HTTP 401")
        provider = { null }
        assertTrue(removals.runPending("dev-1", attempt = 3))
        assertNull(store.get("dev-1"))
        assertLoggedOnlyTheReason("no account to sign in again (HTTP 401)")
    }

    @Test fun aStoreFailureInTheWorkerMeansTryAgainLater() {
        val broken = object : PendingRemovalStore {
            override fun save(removal: PendingRemoval) = Unit
            override fun get(deviceId: String): PendingRemoval? = throw IllegalStateException("keystore")
            override fun clear(deviceId: String) = Unit
        }
        val worker = DeviceRemovals(broken, { }, log = { logs += it })
        assertFalse(worker.runPending("dev-1", attempt = 0))
        assertEquals(listOf("Device removal run failed: IllegalStateException"), logs)
    }
}
