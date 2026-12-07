package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.originate.OriginateError
import com.solutions5060.aria.originate.OriginateException
import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.service.PbxApiClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class WatchOriginateApiTest {
    private val pbx = MockWebServer()

    @Before fun setUp() = pbx.start()

    @After fun tearDown() = pbx.shutdown()

    private val auth = object : PbxAuth {
        override fun savedJwt() = "jwt"
        override fun relogin() = "jwt"
        override fun extensionId() = "e1"
        override fun tenantId() = "t1"
    }

    private fun api(own: String? = null, instance: String? = null) = WatchOriginateApi(
        client = { PbxApiClient(pbx.url("").toString().trimEnd('/')) },
        auth = auth,
        sipInstance = { instance },
        ownRegistrationId = { own },
    )

    private val pixel = MoveDevice("r1", "Pixel", null, null, true, canPlaceCalls = true)

    private val list = """[{"registration_id":"r1","label":"Pixel","online":true,"can_place_calls":true},
        {"registration_id":"r2","label":"Watch","online":true,"can_place_calls":true}]"""

    @Test
    fun devicesWithoutOwnRegistrationStillListed() {
        pbx.enqueue(MockResponse().setBody(list))
        assertEquals(listOf("r1", "r2"), api(own = null).devices().map { it.registrationId })
    }

    @Test
    fun ownRegistrationIsLeftOut() {
        pbx.enqueue(MockResponse().setBody(list))
        assertEquals(listOf("r1"), api(own = "r2").devices().map { it.registrationId })
    }

    @Test
    fun omitsSipInstanceWhenUnknown() {
        pbx.enqueue(MockResponse().setBody("[]"))
        api().devices()
        assertEquals("/api/v1/me/devices", pbx.takeRequest().path)
    }

    @Test
    fun sendsSipInstanceWhenKnown() {
        pbx.enqueue(MockResponse().setBody("[]"))
        api(instance = "urn:uuid:abc").devices()
        assertTrue(pbx.takeRequest().path!!.startsWith("/api/v1/me/devices?sip_instance="))
    }

    @Test
    fun placeSendsNormalizedDestination() {
        pbx.enqueue(MockResponse().setResponseCode(201).setBody("""{"call_id":"c1"}"""))
        assertEquals("c1", api().place("+1 (303) 555-0100", pixel))
        val request = pbx.takeRequest()
        assertEquals("/api/v1/me/calls", request.path)
        val body = org.json.JSONObject(request.body.readUtf8())
        assertEquals("+13035550100", body.getString("destination"))
        assertEquals("r1", body.getString("device_id"))
        assertEquals(2, body.length())
    }

    @Test
    fun unnormalizableDestinationNeverReachesThePbx() {
        try {
            api().place("*97", pixel)
            fail()
        } catch (e: OriginateException) {
            assertEquals(OriginateError.MALFORMED, e.error)
        }
        assertEquals(0, pbx.requestCount)
    }

    @Test
    fun conflictIsDeviceOffline() {
        pbx.enqueue(MockResponse().setResponseCode(409).setBody("{}"))
        try {
            api().place("102", pixel)
            fail()
        } catch (e: OriginateException) {
            assertEquals(OriginateError.DEVICE_OFFLINE, e.error)
        }
    }
}
