package com.solutions5060.aria.wear.account

import com.solutions5060.aria.service.DeviceIdentity
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.watch.WatchLink
import com.solutions5060.aria.watch.WatchNode
import com.solutions5060.aria.watch.WatchPairError
import com.solutions5060.aria.watch.WatchPairResult
import com.solutions5060.aria.watch.WatchPairingController
import com.solutions5060.aria.watch.WatchPairingState
import com.solutions5060.aria.watch.WatchPairingStatus
import com.solutions5060.aria.watch.WatchPairingStore
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.watch.WatchSetupAnswer
import com.solutions5060.aria.watch.WatchSetupNotifier
import com.solutions5060.aria.watch.WatchSetupRequests
import com.solutions5060.aria.wear.service.WatchPushSync
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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

/**
 * Both real state machines and the serialized messages between them. The Data Layer,
 * notification, PBX and gateway are local fixtures. No device or real account is used.
 */
class PhoneWatchSetupTest {
    private val watch = WatchNode("watch", "Pixel Watch")
    private val store = testStore(null)
    private val pbx = MockWebServer()
    private val identity = DeviceIdentity("Pixel Watch", "1.0")
    private var gatewayCalls = 0
    private var watchToken = "watch-push"
    private var posted = false
    private var notifications = true
    private var signedIn = true
    private var answer: WatchSetupAnswer? = null
    private var loseReply = false
    private var heldReply: WatchPairResult? = null
    private var loseState = false
    private val removed = mutableListOf<String>()
    private val messages = mutableListOf<String>()
    private val phone = object : WatchPairingStore {
        override var generation = 0L
        override var deviceId: String? = null
        override var paired = false
        override var watchName: String? = null
        override var nodeId: String? = null
        override var lastSeq = 0L
    }

    @Before fun start() = pbx.start()
    @After fun finish() = pbx.shutdown()

    private fun login() {
        pbx.enqueue(MockResponse().setBody("""{"token":"jwt","extension_id":"line","tenant_id":"tenant"}"""))
    }

    private fun accept(device: String) {
        login()
        pbx.enqueue(MockResponse().setBody(
            """{"device_id":"$device","gateway_url":"https://gw.example.com","gateway_token":"gt","sip_domain":"pbx.example.com"}""",
        ))
    }

    private val gateway = object : WatchGateway {
        override fun register(
            gatewayUrl: String,
            gatewayToken: String,
            credentials: SipCredentials,
            pushToken: String,
        ): String {
            assertEquals("https://gw.example.com", gatewayUrl)
            assertEquals("gt", gatewayToken)
            assertEquals("101", credentials.username)
            assertEquals(watchToken, pushToken)
            gatewayCalls++
            return "gateway-device"
        }
    }

    private fun client() = PbxApiClient(pbx.url("").toString().trimEnd('/'))

    private val handler = WatchPairingHandler(
        store = store,
        register = {
            WatchRegistration(
                ::client, WatchPbxAuth(store, ::client) {}, store, gateway, { watchToken }, { identity },
            ).register()
        },
        wipe = store::wipe,
        reply = { result ->
            messages += WatchPaths.PAIR_RESULT
            val received = checkNotNull(WatchPairResult.fromBytes(result.toBytes()))
            if (loseReply) heldReply = received else controller.onPairResult(watch.id, received)
        },
    )

    private val link = object : WatchLink {
        override suspend fun watchNode() = watch
        override suspend fun reachableNodes() = listOf(watch)
        override suspend fun send(nodeId: String, path: String, bytes: ByteArray) {
            assertEquals(watch.id, nodeId)
            messages += path
            when (path) {
                WatchPaths.PAIR -> handler.onPair(bytes)
                WatchPaths.SETUP_REQUEST_RESULT -> answer = checkNotNull(WatchSetupAnswer.fromBytes(bytes))
                else -> error("Unexpected setup message")
            }
        }
        override suspend fun putState(state: WatchPairingState) {
            messages += WatchPaths.PAIRING_STATE
            if (!loseState) handler.onPairingState(state.toBytes())
        }
    }

    private val controller: WatchPairingController = WatchPairingController(
        link, phone, { testPayload(generation = it) }, unregisterOnPbx = { removed += it },
        clock = { 1234L }, pairTimeoutMillis = 200L, mayShareAccount = { signedIn },
    )
    private val notifier = object : WatchSetupNotifier {
        override fun offer(watch: WatchNode): Boolean { posted = true; return true }
        override fun settingUp(watch: WatchNode) = Unit
        override fun failed(watch: WatchNode, error: WatchPairError?) = Unit
        override fun cancel() { posted = false }
    }
    private val requests = WatchSetupRequests(
        link, { signedIn }, { notifications }, notifier,
        pair = { controller.pair(it); controller.status.value },
    )

    @Test fun setupWaitsForPhoneApprovalThenAuthenticatesAndRegistersOnlyTheWatch() = runTest {
        requests.onSetupRequest(watch.id)
        assertEquals(WatchSetupAnswer.NOTIFIED, answer)
        assertTrue(posted)
        assertNull(store.account())
        assertEquals(0, pbx.requestCount)
        accept("w1")
        requests.onSetUpTapped(watch.id, watch.displayName)
        assertFalse(posted)
        assertTrue(phone.paired)
        assertEquals(phone.generation, store.heldGeneration)
        assertEquals("w1", store.pbxDeviceId)
        assertEquals(store.pbxDeviceId, phone.deviceId)
        assertEquals(1, gatewayCalls)
        assertEquals(
            listOf(WatchPaths.SETUP_REQUEST_RESULT, WatchPaths.PAIR, WatchPaths.PAIR_RESULT, WatchPaths.PAIRING_STATE),
            messages,
        )
        assertEquals(2, pbx.requestCount)
        val login = pbx.takeRequest()
        assertEquals("/api/v1/auth/extension-login", login.path)
        assertEquals("101", JSONObject(login.body.readUtf8()).getString("extension_number"))
        val registration = pbx.takeRequest()
        assertEquals("/api/v1/devices/register", registration.path)
        assertEquals("Bearer jwt", registration.getHeader("Authorization"))
        val body = JSONObject(registration.body.readUtf8())
        assertEquals("wearos", body.getString("platform"))
        assertEquals("watch-push", body.getString("push_token"))
        assertFalse(body.has("line_push_token"))
    }

    @Test fun aDelayedPushTokenCompletesTheSamePhonePairing() = runTest {
        watchToken = ""
        accept("delayed")
        controller.pair(watch.id)
        val pairedGeneration = phone.generation
        assertTrue(phone.paired)
        assertEquals("delayed", phone.deviceId)
        assertTrue(store.pushSyncPending)
        assertNull(store.pushToken)
        val updates = mutableListOf<String>()
        val sync = WatchPushSync(
            store, fetch = { watchToken },
            updatePbx = { id, token -> client().updatePushToken(checkNotNull(store.jwt()), id, token) },
            updateGateway = { updates += it; true },
        )
        assertFalse(sync.run())
        assertEquals(2, pbx.requestCount)
        pbx.enqueue(MockResponse().setResponseCode(204))
        watchToken = "watch-push"
        assertTrue(sync.run())
        assertFalse(store.pushSyncPending)
        assertEquals(listOf("watch-push"), updates)
        assertEquals(3, pbx.requestCount)
        pbx.takeRequest() // Login
        pbx.takeRequest() // Wear registration
        assertEquals("/api/v1/devices/delayed/push-token", pbx.takeRequest().path)
        assertEquals(pairedGeneration, store.heldGeneration)
        assertEquals(pairedGeneration, phone.generation)
        assertEquals(phone.deviceId, store.pbxDeviceId)
        assertEquals(1, messages.count { it == WatchPaths.PAIR_RESULT })
        assertEquals(1, gatewayCalls)
        assertTrue(phone.paired)
    }

    @Test fun aLegacyServerRefusalCannotSignTheWatchInLaterWithoutAFreshPhoneRequest() = runTest {
        watchToken = ""
        loseState = true
        login()
        pbx.enqueue(MockResponse().setResponseCode(400).setBody("{}"))
        controller.pair(watch.id)
        assertEquals(WatchPairingStatus.Failed(WatchPairError.PUSH_UNAVAILABLE), controller.status.value)
        assertFalse(phone.paired)
        assertNull(store.account())
        assertEquals(2, pbx.requestCount)
        val refused = phone.generation

        // The phone's unpair never arrived. A delayed duplicate must not use the new token.
        watchToken = "watch-push"
        accept("retry")
        handler.onPair(testPayload(generation = refused).toBytes())
        assertEquals(2, pbx.requestCount)
        assertNull(store.account())
        assertEquals(0, gatewayCalls)
        assertEquals(refused, store.lastUnpairedGeneration)

        loseState = false
        controller.pair(watch.id)
        assertTrue(phone.paired)
        assertTrue(phone.generation > refused)
        assertEquals("retry", phone.deviceId)
        assertEquals(phone.deviceId, store.pbxDeviceId)
        assertEquals(1, gatewayCalls)
    }

    @Test fun settingsRestoresAReinstalledWatchWithoutNotificationsAndIgnoresTheOldState() = runTest {
        accept("old")
        controller.pair(watch.id)
        val first = phone.generation
        store.wipe()
        notifications = false
        requests.onSetupRequest(watch.id)
        assertEquals(WatchSetupAnswer.OPEN_PHONE, answer)
        assertTrue(phone.paired)
        assertFalse(posted)
        assertNull(store.account())
        accept("new")
        controller.pair(watch.id)
        assertEquals(listOf("old"), removed)
        assertEquals(WatchPairingStatus.Paired(watch.displayName), controller.status.value)
        assertTrue(phone.generation > first)
        assertEquals(phone.generation, store.heldGeneration)
        handler.onPairingState(WatchPairingState(first, false).toBytes())
        assertEquals("new", phone.deviceId)
        assertEquals("new", store.pbxDeviceId)
        controller.unpair()
        assertEquals(listOf("old", "new"), removed)
        assertNull(store.account())
        assertFalse(phone.paired)
    }

    @Test fun signingOutDuringSetupCannotSendTheAccountFromAnOldNotification() = runTest {
        requests.onSetupRequest(watch.id)
        assertTrue(posted)
        signedIn = false
        requests.onSetUpTapped(watch.id, watch.displayName)
        assertEquals(listOf(WatchPaths.SETUP_REQUEST_RESULT), messages)
        assertNull(store.account())
        assertEquals(0, pbx.requestCount)
        assertFalse(phone.paired)
    }

    @Test fun aRefusedLoginDoesNotLeaveHalfAPairingAndCanBeRetried() = runTest {
        pbx.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
        controller.pair(watch.id)
        assertEquals(WatchPairingStatus.Failed(WatchPairError.SIGN_IN_FAILED), controller.status.value)
        assertNull(store.account())
        assertFalse(phone.paired)
        assertEquals(0, gatewayCalls)
        accept("w2")
        controller.pair(watch.id)
        assertTrue(phone.paired)
        assertEquals("w2", store.pbxDeviceId)
        assertEquals(1, gatewayCalls)
    }

    @Test fun aNetworkFailureCannotLeaveAnUnusableWatchIfThePhoneDisconnects() = runTest {
        loseState = true
        pbx.enqueue(MockResponse().setResponseCode(503).setBody("{}"))
        controller.pair(watch.id)
        assertEquals(WatchPairingStatus.Failed(WatchPairError.NETWORK), controller.status.value)
        assertFalse(phone.paired)
        assertTrue("failed setup must return to the setup screen", store.account() == null)
        assertEquals(phone.generation, store.lastUnpairedGeneration)
        loseState = false
        accept("retry")
        controller.pair(watch.id)
        assertTrue(phone.paired)
        assertEquals("retry", store.pbxDeviceId)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aLateReplyDuringRetryCannotRemoveTheReplacementOrWipeItsAccount() = runTest {
        // Hold the replies, just as when the phone loses its link after the PBX has
        // registered the watch. The PBX can return the same device id on retry.
        loseReply = true
        val pairing = WatchPairingController(
            link, phone, { testPayload(generation = it) }, unregisterOnPbx = { removed += it },
            clock = { 1234L }, pairTimeoutMillis = 200L, scope = this,
        )
        accept("same-device")
        pairing.pair(watch.id)
        val first = checkNotNull(heldReply)
        assertNull(store.account())
        assertFalse(phone.paired)

        accept("same-device")
        val retry = launch { pairing.pair(watch.id) }
        runCurrent()
        val second = checkNotNull(heldReply)
        assertTrue(second.generation > first.generation)
        assertEquals(second.generation, store.heldGeneration)

        pairing.onPairResult(watch.id, first)
        runCurrent()
        assertEquals("late cleanup must leave the retry signed in", second.generation, store.heldGeneration)
        pairing.onPairResult(watch.id, second)
        retry.join()
        runCurrent()
        assertTrue(removed.isEmpty())
        assertTrue(phone.paired)
        assertEquals(phone.generation, store.heldGeneration)
        assertEquals("same-device", phone.deviceId)
        assertEquals(phone.deviceId, store.pbxDeviceId)
    }

    @Test fun aLostReplyClearsBothEndsAndARetryCanComplete() = runTest {
        loseReply = true
        accept("previous")
        controller.pair(watch.id)
        assertEquals(WatchPairingStatus.Failed(WatchPairError.NETWORK), controller.status.value)
        assertFalse(phone.paired)
        assertNull(store.account())
        loseReply = false
        accept("after-reconnect")
        controller.pair(watch.id)
        assertTrue(phone.paired)
        assertEquals("after-reconnect", store.pbxDeviceId)
        assertEquals("after-reconnect", phone.deviceId)
    }
}
