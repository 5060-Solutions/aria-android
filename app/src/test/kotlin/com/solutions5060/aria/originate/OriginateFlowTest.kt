package com.solutions5060.aria.originate

import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.move.MoveJson
import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeApi(
    var devices: List<MoveDevice> = emptyList(),
    var placeError: OriginateError? = null,
    var statuses: MutableList<Any> = mutableListOf(),
) : OriginateApi {
    val placed = mutableListOf<Pair<String, String>>()
    var statusCalls = 0

    override fun devices() = devices

    override fun place(destination: String, device: MoveDevice): String {
        placeError?.let { throw OriginateException(it) }
        placed += destination to device.registrationId
        return "call-1"
    }

    override fun status(callId: String): CallReport {
        statusCalls++
        val next = if (statuses.isEmpty()) OriginateStatus.PENDING else statuses.removeAt(0)
        if (next is Exception) throw next
        return if (next is CallReport) next else CallReport(next as OriginateStatus)
    }
}

class OriginateFlowTest {

    private val desk = MoveDevice("r1", "Desk phone", null, null, true, canPlaceCalls = true)
    private var emergency = false
    private var pauses = 0

    private fun flow(api: FakeApi, maxPolls: Int = 45) =
        OriginateFlow(api, isEmergency = { emergency }, pause = { pauses++ }, maxPolls = maxPolls)

    @Test
    fun aFailedCallCarriesTheDetailToTheState() = runTest {
        val f = flow(FakeApi(statuses = mutableListOf(CallReport(OriginateStatus.FAILED, "busy here"))))
        f.start("5550100", desk)
        assertEquals(OriginateState.Failed(OriginateError.CALL_FAILED, "busy here"), f.state.value)
    }

    @Test
    fun offersTheDevicesTheApiReturns() = runTest {
        val f = flow(FakeApi(devices = listOf(desk)))
        f.loadDevices()
        assertEquals(OriginateState.Choosing(listOf(desk)), f.state.value)
    }

    @Test
    fun aFailedDeviceListIsAnError() = runTest {
        val api = object : OriginateApi by FakeApi() {
            override fun devices(): List<MoveDevice> = throw java.io.IOException("down")
        }
        val f = OriginateFlow(api, { false }, { })
        f.loadDevices()
        assertEquals(OriginateState.Failed(OriginateError.NETWORK), f.state.value)
    }

    @Test
    fun followsTheCallToConnected() = runTest {
        val api = FakeApi(statuses = mutableListOf(OriginateStatus.PENDING, OriginateStatus.RINGING, OriginateStatus.CONNECTED))
        val f = flow(api)
        f.start(" +15550100 ", desk)
        assertEquals(listOf("+15550100" to "r1"), api.placed)
        assertEquals(OriginateState.Connected(desk), f.state.value)
        assertEquals(3, api.statusCalls)
        assertEquals(2, pauses)
    }

    @Test
    fun failedAndExpiredEndTheFlow() = runTest {
        val failed = flow(FakeApi(statuses = mutableListOf(OriginateStatus.RINGING, OriginateStatus.FAILED)))
        failed.start("5550100", desk)
        assertEquals(OriginateState.Failed(OriginateError.CALL_FAILED), failed.state.value)
        val expired = flow(FakeApi(statuses = mutableListOf(OriginateStatus.EXPIRED)))
        expired.start("5550100", desk)
        assertEquals(OriginateState.Failed(OriginateError.EXPIRED), expired.state.value)
    }

    @Test
    fun givesUpWhenTheCallNeverSettles() = runTest {
        val f = flow(FakeApi(), maxPolls = 3)
        f.start("5550100", desk)
        assertEquals(OriginateState.Failed(OriginateError.EXPIRED), f.state.value)
    }

    @Test
    fun anEmergencyNumberNeverReachesThePbx() = runTest {
        emergency = true
        val api = FakeApi()
        val f = flow(api)
        f.start("911", desk)
        assertEquals(OriginateState.Failed(OriginateError.EMERGENCY), f.state.value)
        assertTrue(api.placed.isEmpty())
    }

    @Test
    fun everyRefusalIsReported() = runTest {
        for (error in listOf(
            OriginateError.MALFORMED, OriginateError.NO_EXTENSION, OriginateError.NOT_YOUR_DEVICE,
            OriginateError.DEVICE_OFFLINE, OriginateError.CALLING_RULES, OriginateError.LIMITS,
        )) {
            val f = flow(FakeApi(placeError = error))
            f.start("5550100", desk)
            assertEquals(OriginateState.Failed(error), f.state.value)
        }
    }

    @Test
    fun toleratesOneBlipInStatusButNotThree() = runTest {
        val blip = java.io.IOException("blip")
        val ok = flow(FakeApi(statuses = mutableListOf(blip, OriginateStatus.CONNECTED)))
        ok.start("5550100", desk)
        assertEquals(OriginateState.Connected(desk), ok.state.value)
        val dead = flow(FakeApi(statuses = mutableListOf(blip, blip, blip, OriginateStatus.CONNECTED)))
        dead.start("5550100", desk)
        assertEquals(OriginateState.Failed(OriginateError.NETWORK), dead.state.value)
    }

    @Test
    fun mapsHttpCodesToErrors() {
        assertEquals(OriginateError.MALFORMED, OriginateError.forCode(400))
        assertEquals(OriginateError.NO_EXTENSION, OriginateError.forCode(403))
        assertEquals(OriginateError.NOT_YOUR_DEVICE, OriginateError.forCode(404))
        assertEquals(OriginateError.DEVICE_OFFLINE, OriginateError.forCode(409))
        assertEquals(OriginateError.CALLING_RULES, OriginateError.forCode(422))
        assertEquals(OriginateError.LIMITS, OriginateError.forCode(429))
        assertEquals(OriginateError.NETWORK, OriginateError.forCode(500))
    }

    @Test
    fun readsCanPlaceCallsAndOffersOnlyThoseDevices() {
        val json = """[{"registration_id":"a","label":"Desk","online":true,"can_place_calls":true},
            {"registration_id":"b","label":"Laptop","online":true,"can_place_calls":false},
            {"registration_id":"c","label":"Old PBX device","online":true},
            {"registration_id":"me","label":"This phone","online":true,"can_place_calls":true}]"""
        val all = MoveJson.devices(json)
        assertEquals(listOf("a", "me"), all.filter { it.canPlaceCalls }.map { it.registrationId })
        assertEquals(listOf("a"), OriginateJson.offered(all, "me").map { it.registrationId })
    }
}

class OriginateStatusParsingTest {
    @Test
    fun readsTheDetailOfAFailedCall() {
        val failed = OriginateJson.status("""{"id":"x","extension_id":"e","destination":"5550100","status":"failed","detail":"device declined","created_at":"a","updated_at":"b"}""")
        assertEquals(CallReport(OriginateStatus.FAILED, "device declined"), failed)
    }

    @Test
    fun aNullOrBlankDetailIsNoDetail() {
        assertEquals(null, OriginateJson.status("""{"status":"failed","detail":null}""").detail)
        assertEquals(null, OriginateJson.status("""{"status":"failed","detail":"  "}""").detail)
    }

    @Test
    fun readsTheTopLevelStatus() {
        for (status in OriginateStatus.entries) {
            assertEquals(status, OriginateJson.status("""{"id":"x","status":"${status.wire}"}""").status)
        }
    }

    @Test
    fun anUnknownOrMissingStatusIsAClearFailure() {
        for (json in listOf("""{"status":"teleporting"}""", """{"id":"x"}""", """{"status":null}""", """{"call":{"status":"ringing"}}""")) {
            try {
                OriginateJson.status(json)
                throw AssertionError("expected failure for $json")
            } catch (e: OriginateException) {
                assertEquals(OriginateError.STATUS_UNAVAILABLE, e.error)
            }
        }
    }

    @Test
    fun aStatusThePbxCannotGiveEndsTheWaitAtOnce() = runTest {
        var polls = 0
        val api = object : OriginateApi by FakeApi() {
            override fun place(destination: String, device: MoveDevice) = "c"
            override fun status(callId: String): CallReport {
                polls++
                throw OriginateException(OriginateError.STATUS_UNAVAILABLE)
            }
        }
        val f = OriginateFlow(api, { false }, { })
        f.start("5550100", MoveDevice("r1", "Desk", null, null, true, canPlaceCalls = true))
        assertEquals(OriginateState.Failed(OriginateError.STATUS_UNAVAILABLE), f.state.value)
        assertEquals(1, polls)
    }
}

class OriginateAvailabilityTest {
    private val desk = MoveDevice("r1", "Desk", null, null, true, canPlaceCalls = true)

    @Test
    fun showsOnlyWhenTheFlowFoundADeviceAndTheNumberIsOrdinary() = runTest {
        val f = OriginateFlow(FakeApi(devices = listOf(desk)), { false }, { })
        assertEquals(false, f.canOffer.value)
        f.probe()
        assertEquals(true, f.canOffer.value)
        assertEquals(true, OriginateOffer.visible(true, "5550100") { false })
        assertEquals(false, OriginateOffer.visible(true, "") { false })
        assertEquals(false, OriginateOffer.visible(false, "5550100") { false })
        assertEquals(false, OriginateOffer.visible(true, "911") { it == "911" })
    }

    @Test
    fun staysHiddenWithNoDevicesOrNoAriaPbx() = runTest {
        val none = OriginateFlow(FakeApi(), { false }, { })
        none.probe()
        assertEquals(false, none.canOffer.value)
        val api = object : OriginateApi by FakeApi() {
            override fun devices(): List<MoveDevice> = throw OriginateException(OriginateError.NOT_YOUR_DEVICE)
        }
        val broken = OriginateFlow(api, { false }, { })
        broken.probe()
        assertEquals(false, broken.canOffer.value)
    }
}

class PbxOriginateApiTest {
    private val server = MockWebServer()
    private val auth = object : PbxAuth {
        override fun savedJwt() = "jwt"
        override fun relogin() = "jwt2"
        override fun extensionId() = "ext"
        override fun tenantId() = "tenant-1"
    }
    private lateinit var api: PbxOriginateApi
    private val device = MoveDevice("reg-1", "Desk", null, null, true, canPlaceCalls = true)

    @Before
    fun setUp() {
        server.start()
        api = PbxOriginateApi({ PbxApiClient(server.url("").toString().trimEnd('/')) }, auth, { "urn:uuid:x" }, { "me" })
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun postsTheCallAndReadsTheId() {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"call_id":"abc"}"""))
        assertEquals("abc", api.place("+15550100", device))
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/me/calls", req.path)
        assertEquals("Bearer jwt", req.getHeader("Authorization"))
        val body = JSONObject(req.body.readUtf8())
        assertEquals("+15550100", body.getString("destination"))
        assertEquals("reg-1", body.getString("device_id"))
    }

    @Test
    fun readsStatusFromTheTenantCall() {
        server.enqueue(MockResponse().setBody("""{"id":"abc","status":"ringing"}"""))
        assertEquals(OriginateStatus.RINGING, api.status("abc").status)
        assertEquals("/api/v1/tenants/tenant-1/calls/abc", server.takeRequest().path)
    }

    @Test
    fun turnsEachErrorCodeIntoItsError() {
        for ((code, error) in mapOf(
            400 to OriginateError.MALFORMED, 403 to OriginateError.NO_EXTENSION, 404 to OriginateError.NOT_YOUR_DEVICE,
            409 to OriginateError.DEVICE_OFFLINE, 422 to OriginateError.CALLING_RULES, 429 to OriginateError.LIMITS,
        )) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"nope"}"""))
            try {
                api.place("5550100", device)
                throw AssertionError("expected $code to fail")
            } catch (e: OriginateException) {
                assertEquals(error, e.error)
            }
        }
    }

    @Test
    fun listsOnlyDevicesThatCanPlaceCalls() {
        server.enqueue(MockResponse().setBody("""[{"registration_id":"a","label":"Desk","online":true,"can_place_calls":true},
            {"registration_id":"b","label":"Other","online":true,"can_place_calls":false}]"""))
        assertEquals(listOf("a"), api.devices().map { it.registrationId })
        assertTrue(server.takeRequest().path!!.startsWith("/api/v1/me/devices?sip_instance="))
    }

    @Test
    fun leavesOutThisPhone() {
        server.enqueue(MockResponse().setBody("""[{"registration_id":"me","label":"This phone","online":true,"can_place_calls":true},
            {"registration_id":"a","label":"Desk","online":true,"can_place_calls":true}]"""))
        assertEquals(listOf("a"), api.devices().map { it.registrationId })
    }

    @Test
    fun refusesToListWhenThisPhoneIsNotKnown() {
        val unknown = PbxOriginateApi({ PbxApiClient(server.url("").toString().trimEnd('/')) }, auth, { "urn:uuid:x" }, { null })
        server.enqueue(MockResponse().setBody("""[{"registration_id":"a","label":"Desk","online":true,"can_place_calls":true}]"""))
        try {
            unknown.devices()
            throw AssertionError("expected failure")
        } catch (e: OriginateException) {
            assertEquals(OriginateError.NETWORK, e.error)
        }
    }

    @Test
    fun aStatusEndpointThePbxDoesNotHaveIsAClearFailure() {
        for (code in listOf(401, 403, 404)) {
            // A 401 is retried once with a fresh login before it counts.
            repeat(if (code == 401) 2 else 1) { server.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"no"}""")) }
            try {
                api.status("abc")
                throw AssertionError("expected $code to fail")
            } catch (e: OriginateException) {
                assertEquals(OriginateError.STATUS_UNAVAILABLE, e.error)
            }
        }
    }
}
