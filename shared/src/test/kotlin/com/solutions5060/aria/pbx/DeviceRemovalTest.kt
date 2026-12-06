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
        assertEquals(DeviceRemoval.DONE, client.removeDevice("tok", "dev-1"))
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
            assertEquals("status $code", expected, client.removeDevice("tok", "dev-1"))
        }
    }

    @Test fun anUnreachableServerIsRetried() {
        val client = PbxApiClient(pbx.url("").toString().trimEnd('/'))
        pbx.shutdown()
        assertEquals(DeviceRemoval.RETRY, client.removeDevice("tok", "dev-1"))
    }
}

class PendingRemovalJsonTest {
    @Test fun roundTrips() {
        val removal = PendingRemoval("https://pbx.example.com", "dev-1", "jwt-x")
        assertEquals(removal, PendingRemoval.fromJson(removal.toJson()))
    }

    @Test fun garbageIsNull() {
        assertNull(PendingRemoval.fromJson("not json"))
        assertNull(PendingRemoval.fromJson("""{"api_url":"u"}"""))
    }
}

class DeviceRemovalsTest {
    private val store = FakeRemovalStore()
    private val scheduled = mutableListOf<String>()
    private val calls = mutableListOf<String>()
    private val answers = ArrayDeque<DeviceRemoval>()
    private val removals = DeviceRemovals(
        store = store,
        scheduler = { scheduled += it },
        attempt = { _, jwt, deviceId ->
            calls += "$deviceId:$jwt"
            answers.removeFirst()
        },
    )
    private val record = PendingRemoval("https://pbx.example.com", "dev-1", "jwt-1")

    @Test fun doneClearsTheRecordAndSchedulesNothing() {
        answers += DeviceRemoval.DONE
        assertEquals(DeviceRemoval.DONE, removals.request(record))
        assertNull(store.get("dev-1"))
        assertTrue(scheduled.isEmpty())
    }

    @Test fun aBadGatewayKeepsTheRecordAndSchedulesARetry() {
        answers += DeviceRemoval.RETRY
        assertEquals(DeviceRemoval.RETRY, removals.request(record))
        assertEquals(record, store.get("dev-1"))
        assertEquals(listOf("dev-1"), scheduled)
    }

    @Test fun givingUpClearsTheRecord() {
        answers += DeviceRemoval.GIVE_UP
        removals.request(record)
        assertNull(store.get("dev-1"))
        assertTrue(scheduled.isEmpty())
    }

    @Test fun unauthorizedWithoutAnAccountGivesUp() {
        answers += DeviceRemoval.UNAUTHORIZED
        assertEquals(DeviceRemoval.GIVE_UP, removals.request(record))
        assertNull(store.get("dev-1"))
        assertEquals(1, calls.size)
    }

    @Test fun unauthorizedWithAnAccountLogsInOnceAndTriesAgain() {
        answers += DeviceRemoval.UNAUTHORIZED
        answers += DeviceRemoval.DONE
        assertEquals(DeviceRemoval.DONE, removals.request(record, reauth = { "jwt-2" }))
        assertEquals(listOf("dev-1:jwt-1", "dev-1:jwt-2"), calls)
        assertNull(store.get("dev-1"))
    }

    @Test fun theRenewedJwtIsKeptForARetry() {
        answers += DeviceRemoval.UNAUTHORIZED
        answers += DeviceRemoval.RETRY
        removals.request(record, reauth = { "jwt-2" })
        assertEquals("jwt-2", store.get("dev-1")!!.jwt)
        assertEquals(listOf("dev-1"), scheduled)
    }

    @Test fun aSecondUnauthorizedGivesUpWithoutAThirdTry() {
        answers += DeviceRemoval.UNAUTHORIZED
        answers += DeviceRemoval.UNAUTHORIZED
        assertEquals(DeviceRemoval.GIVE_UP, removals.request(record, reauth = { "jwt-2" }))
        assertEquals(2, calls.size)
        assertNull(store.get("dev-1"))
    }

    @Test fun aFailedLoginOverTheNetworkIsRetriedLater() {
        answers += DeviceRemoval.UNAUTHORIZED
        assertEquals(DeviceRemoval.RETRY, removals.request(record, reauth = { throw IOException("offline") }))
        assertEquals(record, store.get("dev-1"))
        assertEquals(listOf("dev-1"), scheduled)
    }

    @Test fun aRefusedLoginGivesUp() {
        answers += DeviceRemoval.UNAUTHORIZED
        assertEquals(
            DeviceRemoval.GIVE_UP,
            removals.request(record, reauth = { throw PbxApiClient.HttpException(401, "no") }),
        )
        assertNull(store.get("dev-1"))
    }

    @Test fun anUnexpectedFailureNeverEscapes() {
        val boom = DeviceRemovals(store, { scheduled += it }, { _, _, _ -> throw IllegalStateException("x") })
        assertEquals(DeviceRemoval.GIVE_UP, boom.request(record))
        assertNull(store.get("dev-1"))
    }

    @Test fun theWorkerFinishesOnDoneAndClears() {
        store.save(record)
        answers += DeviceRemoval.DONE
        assertTrue(removals.runPending("dev-1", attempt = 0))
        assertNull(store.get("dev-1"))
    }

    @Test fun theWorkerKeepsTheRecordAndAsksForAnotherRunOnRetry() {
        store.save(record)
        answers += DeviceRemoval.RETRY
        assertFalse(removals.runPending("dev-1", attempt = 0))
        assertEquals(record, store.get("dev-1"))
    }

    @Test fun theWorkerClearsOnGiveUp() {
        store.save(record)
        answers += DeviceRemoval.GIVE_UP
        assertTrue(removals.runPending("dev-1", attempt = 0))
        assertNull(store.get("dev-1"))
    }

    @Test fun theWorkerStopsAfterTooManyAttempts() {
        store.save(record)
        assertTrue(removals.runPending("dev-1", attempt = DeviceRemovals.MAX_ATTEMPTS))
        assertNull(store.get("dev-1"))
        assertTrue(calls.isEmpty())
    }

    @Test fun theWorkerHasNothingToDoWithoutARecord() {
        assertTrue(removals.runPending("dev-9", attempt = 0))
        assertTrue(calls.isEmpty())
    }

    @Test fun theWorkerDoesNotReauthenticate() {
        store.save(record)
        answers += DeviceRemoval.UNAUTHORIZED
        assertTrue(removals.runPending("dev-1", attempt = 0))
        assertNull(store.get("dev-1"))
    }
}
