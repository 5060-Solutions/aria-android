package com.solutions5060.aria.service

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

class PbxApiClientDeviceNameTest {

    private val pbx = MockWebServer()

    @Before
    fun setUp() = pbx.start()

    @After
    fun tearDown() = pbx.shutdown()

    private fun register(deviceName: String?, appVersion: String? = null): JSONObject {
        pbx.enqueue(MockResponse().setBody("""{"device_id":"d1","gateway_token":"gt"}"""))
        val client = PbxApiClient(pbx.url("").toString().trimEnd('/'))
        if (deviceName == null) client.registerDevice("jwt", "push", "android")
        else client.registerDevice("jwt", "push", "wearos", deviceName, appVersion)
        return JSONObject(pbx.takeRequest().body.readUtf8())
    }

    @Test
    fun deviceNameIsSentWhenGiven() {
        val body = register("Wear OS watch")
        assertEquals("Wear OS watch", body.getString("device_name"))
        assertEquals("wearos", body.getString("platform"))
    }

    @Test
    fun deviceNameIsAbsentByDefault() {
        assertFalse(register(null).has("device_name"))
    }

    @Test
    fun appVersionIsSentWhenGiven() {
        assertEquals("1.4.2", register("Pixel 8 Pro", "1.4.2").getString("app_version"))
    }

    @Test
    fun appVersionIsAbsentByDefault() {
        assertFalse(register("Pixel 8 Pro").has("app_version"))
    }
}
