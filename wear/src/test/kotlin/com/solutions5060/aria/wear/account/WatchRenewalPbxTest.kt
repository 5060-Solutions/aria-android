package com.solutions5060.aria.wear.account

import com.solutions5060.aria.service.GatewayTokenRenewal
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.service.WatchRenewalPbx
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WatchRenewalPbxTest {
    private val pbx = MockWebServer()

    @Before
    fun setUp() = pbx.start()

    @After
    fun tearDown() = pbx.shutdown()

    @Test
    fun ownDeviceGoneIsNeverRegisteredAgain() {
        val store = testStore().also {
            it.pbxDeviceId = "d1"
            it.saveLogin(PbxApiClient.LoginResult("jwt", "e", "t"))
        }
        var marked = 0
        val pbxSide = WatchRenewalPbx(store, { PbxApiClient(pbx.url("").toString().trimEnd('/')) }) { marked++ }
        val renewal = GatewayTokenRenewal(pbxSide, install = {}, log = {})
        pbx.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        pbx.enqueue(MockResponse().setBody("{\"token\":\"jwt2\",\"extension_id\":\"e\",\"tenant_id\":\"t\"}"))

        assertNull(runBlocking { renewal.renew(renewal.generation) })

        assertTrue(store.needsPairing)
        assertTrue(marked >= 1)
        val paths = (1..pbx.requestCount).map { pbx.takeRequest().path }
        assertFalse(paths.toString(), paths.any { it == "/api/v1/devices/register" })
        assertEquals(2, paths.size)
    }
}
