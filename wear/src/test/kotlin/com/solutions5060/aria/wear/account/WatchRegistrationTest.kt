package com.solutions5060.aria.wear.account

import com.solutions5060.aria.service.DeviceIdentity
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.watch.WatchPairError
import com.solutions5060.aria.watch.WatchPairResult
import com.solutions5060.aria.wear.service.WatchPushSync
import com.solutions5060.aria.wear.service.WatchEngine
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
import uniffi.aria_mobile.SipCredentials
import java.io.IOException

class WatchRegistrationTest {

    private class FakeGateway(private val failure: Exception? = null) : WatchGateway {
        var calls = 0
        var lastToken: String? = null
        var lastPush: String? = null
        var lastUrl: String? = null
        override fun register(
            gatewayUrl: String,
            gatewayToken: String,
            credentials: SipCredentials,
            pushToken: String,
        ): String {
            calls++
            lastUrl = gatewayUrl
            lastToken = gatewayToken
            lastPush = pushToken
            failure?.let { throw it }
            return "g1"
        }
    }

    private val pbx = MockWebServer()
    private val gateway = FakeGateway()
    private val store = testStore()
    private var pushToken = "push-1"
    private val identity = DeviceIdentity("Google Pixel Watch 3", "1.4.2")

    @Before
    fun setUp() = pbx.start()

    @After
    fun tearDown() = pbx.shutdown()

    private fun client() = PbxApiClient(pbx.url("").toString().trimEnd('/'))

    private fun registration(gw: WatchGateway = gateway): WatchRegistration {
        val auth = WatchPbxAuth(store, ::client) {}
        return WatchRegistration(::client, auth, store, gw, pushToken = { pushToken }, identity = { identity })
    }

    private val loginOk = MockResponse().setBody("""{"token":"jwt","extension_id":"e1","tenant_id":"t1"}""")

    private fun registerOk(token: String = "gt") = MockResponse().setBody(
        """{"device_id":"d1","sip_domain":"pbx.example.com","gateway_url":"https://gw.example.com",""" +
            """"gateway_token":"$token","sip_transport":"tls","sip_port":5061}""",
    )

    @Test
    fun registersAsWearOsWithModelAndVersion() {
        pbx.enqueue(loginOk)
        pbx.enqueue(registerOk())
        val result = registration().register()
        assertEquals(WatchRegistrationResult.Registered("d1", "g1"), result)
        pbx.takeRequest()
        val body = JSONObject(pbx.takeRequest().body.readUtf8())
        assertEquals(WearPlatform.PLATFORM, body.getString("platform"))
        assertEquals("Google Pixel Watch 3", body.getString("device_name"))
        assertEquals("1.4.2", body.getString("app_version"))
        assertEquals("push-1", body.getString("push_token"))
        assertEquals("d1", store.pbxDeviceId)
        assertEquals("gt", store.gatewayToken)
        assertEquals("https://gw.example.com", gateway.lastUrl)
        assertEquals("gt", gateway.lastToken)
    }

    @Test
    fun gatewayRegisteredWithOriginate() {
        val credentials = SipCredentials("101", "pw", "pbx.example.com", null, "tls", 5061u, null, "Alex")
        val reg = WatchEngine.registration(credentials, "tok", identity)
        assertTrue(reg.originate)
        assertEquals("wearos", reg.platform)
        assertEquals("com.solutions5060.aria", reg.bundleId)
        assertEquals("tok", reg.pushToken)
        assertEquals("Google Pixel Watch 3", reg.deviceModel)
        assertEquals("1.4.2", reg.appVersion)
    }

    @Test
    fun platformRefusedIsPlatformUnsupported() {
        pbx.enqueue(loginOk)
        pbx.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"unsupported platform"}"""))
        assertEquals(WatchRegistrationResult.PlatformUnsupported, registration().register())
        assertEquals(0, gateway.calls)
    }

    @Test
    fun storedDeviceWithoutTokenRenews() {
        pbx.enqueue(loginOk)
        pbx.enqueue(MockResponse().setResponseCode(502).setBody("""{"error":"gateway down","device_id":"d1"}"""))
        pbx.enqueue(MockResponse().setBody("""{"gateway_token":"renewed"}"""))
        assertEquals(WatchRegistrationResult.Registered("d1", "g1"), registration().register())
        pbx.takeRequest()
        pbx.takeRequest()
        assertEquals("/api/v1/devices/d1/gateway-token", pbx.takeRequest().path)
        assertEquals("renewed", gateway.lastToken)
    }

    @Test
    fun pairWithoutFcmRepliesOnceThenUpdatesTheSameDevice() {
        pushToken = ""
        pbx.enqueue(loginOk)
        pbx.enqueue(registerOk())
        val replies = mutableListOf<WatchPairResult>()
        val handler = WatchPairingHandler(store, { registration().register() }, store::wipe, { replies += it })
        handler.onPair(testPayload(generation = 300).toBytes())
        assertEquals(listOf(WatchPairResult(300, "d1", null)), replies)
        assertEquals("gt", gateway.lastToken)
        assertEquals("", gateway.lastPush)
        assertTrue(store.pushSyncPending)
        assertNull(store.pushToken)
        pbx.takeRequest()
        val first = pbx.takeRequest()
        assertEquals("Bearer jwt", first.getHeader("Authorization"))
        val body = JSONObject(first.body.readUtf8())
        assertEquals("", body.getString("push_token"))
        assertEquals("wearos", body.getString("platform"))

        val deliveries = mutableListOf<String>()
        val sync = WatchPushSync(
            store, { pushToken },
            { id, token -> client().updatePushToken(store.jwt()!!, id, token) },
            { deliveries += it; true },
        )
        assertFalse(sync.run())
        assertEquals(2, pbx.requestCount)
        pbx.enqueue(MockResponse().setResponseCode(204))
        pushToken = "fcm-1"
        assertTrue(sync.run())
        val put = pbx.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/devices/d1/push-token", put.path)
        assertEquals("Bearer jwt", put.getHeader("Authorization"))
        assertEquals("fcm-1", JSONObject(put.body.readUtf8()).getString("push_token"))
        assertFalse(store.pushSyncPending)
        assertEquals("fcm-1", store.pushToken)
        assertEquals("d1", store.pbxDeviceId)
        assertTrue(sync.run())
        assertEquals(listOf("fcm-1"), deliveries)
        assertEquals(3, pbx.requestCount)
        assertEquals(1, replies.size)
    }

    @Test
    fun emptyTokenCannotBypassSignIn() {
        pushToken = ""
        pbx.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        assertEquals(WatchRegistrationResult.NeedsPairing, registration().register())
        assertEquals(0, gateway.calls)
        assertTrue(store.needsPairing)
    }

    @Test
    fun emptyTokenDoesNotBypassGateway() {
        pushToken = ""
        pbx.enqueue(loginOk)
        pbx.enqueue(registerOk())
        val result = registration(FakeGateway(IOException("down"))).register()
        assertEquals(WatchRegistrationResult.Failed(WatchPairError.NETWORK), result)
        assertTrue(store.pushSyncPending)
    }

    @Test
    fun legacyServerThatRequiresPushDoesNotRegisterGateway() {
        pushToken = ""
        pbx.enqueue(loginOk)
        pbx.enqueue(MockResponse().setResponseCode(400).setBody("{}"))
        assertEquals(WatchRegistrationResult.NoPushToken, registration().register())
        assertEquals(0, gateway.calls)
    }

    @Test
    fun firebaseTimeoutKeepsAnExistingToken() {
        pushToken = ""
        store.pushToken = "old"
        pbx.enqueue(loginOk)
        pbx.enqueue(registerOk())
        assertEquals(WatchRegistrationResult.Registered("d1", "g1"), registration().register())
        assertEquals("old", gateway.lastPush)
        assertFalse(store.pushSyncPending)
    }

    @Test
    fun ownDeviceGoneMeansNeedsPairing() {
        pbx.enqueue(loginOk)
        pbx.enqueue(MockResponse().setResponseCode(502).setBody("""{"error":"gateway down","device_id":"d1"}"""))
        pbx.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
        assertEquals(WatchRegistrationResult.NeedsPairing, registration().register())
        assertEquals(0, gateway.calls)
    }

    @Test
    fun savesTransportFromRegistration() {
        pbx.enqueue(loginOk)
        pbx.enqueue(registerOk())
        registration().register()
        val credentials = store.sipCredentials()!!
        assertEquals("tls", credentials.transport)
        assertEquals(5061.toUShort(), credentials.port)
    }

    @Test
    fun noNetworkIsNetworkFailure() {
        pbx.shutdown()
        assertEquals(
            WatchRegistrationResult.Failed(WatchPairError.NETWORK),
            registration().register(),
        )
    }

    @Test
    fun gatewayFailureIsNetworkFailure() {
        pbx.enqueue(loginOk)
        pbx.enqueue(registerOk())
        val result = registration(FakeGateway(IOException("down"))).register()
        assertEquals(WatchRegistrationResult.Failed(WatchPairError.NETWORK), result)
    }

    @Test
    fun refusedLoginReturnsNeedsPairingAndRemembersIt() {
        pbx.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        assertEquals(WatchRegistrationResult.NeedsPairing, registration().register())
        assertEquals(0, gateway.calls)
    }

    @Test
    fun ownDeviceGoneIsRemembered() {
        pbx.enqueue(loginOk)
        pbx.enqueue(MockResponse().setResponseCode(502).setBody("{\"error\":\"x\",\"device_id\":\"d1\"}"))
        pbx.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        registration().register()
        assertTrue(store.needsPairing)
    }

    @Test
    fun gatewayAuthenticationFailureIsSignInFailed() {
        pbx.enqueue(loginOk)
        pbx.enqueue(registerOk())
        val failure = uniffi.aria_mobile.MobileException.AuthenticationException("no")
        val result = registration(FakeGateway(failure)).register()
        assertEquals(WatchRegistrationResult.Failed(WatchPairError.SIGN_IN_FAILED), result)
    }
}
