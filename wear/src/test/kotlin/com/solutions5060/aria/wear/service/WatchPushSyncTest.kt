package com.solutions5060.aria.wear.service

import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.account.WatchAccountChanges
import com.solutions5060.aria.wear.account.testStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class WatchPushSyncTest {
    private val store = testStore().apply {
        pbxDeviceId = "pbx-device"
        gatewayToken = "gateway-session"
        pushSyncPending = true
    }
    private var token = "delivery-1"
    private val calls = mutableListOf<String>()
    private var pbxFailure: Exception? = null
    private var gatewayReady = true
    private val sync = WatchPushSync(
        store,
        fetch = { calls += "fetch"; token },
        updatePbx = { id, fresh ->
            calls += "pbx $id $fresh"
            pbxFailure?.let { throw it }
        },
        updateGateway = { fresh ->
            assertEquals(fresh, store.pushToken)
            calls += "gateway $fresh"
            gatewayReady
        },
    )

    @Test
    fun missingTokenOrNetworkKeepsIncomingPending() {
        token = ""
        assertFalse(sync.run())
        token = "later"
        pbxFailure = IOException("offline")
        assertFalse(sync.run())
        assertEquals(listOf("fetch", "fetch", "pbx pbx-device later"), calls)
        assertNull(store.pushToken)
        assertTrue(store.pushSyncPending)
        pbxFailure = null
        assertTrue(sync.run())
        assertEquals("later", store.pushToken)
        assertFalse(store.pushSyncPending)
    }

    @Test
    fun newGatewayRegistrationFollowsTokenUpdatesAndIgnoresTheOldEngine() {
        val values = mutableMapOf<String, String?>(GatewayDeviceIds.KEY_PBX to "pbx-device")
        val ids = GatewayDeviceIds(object : GatewayDeviceIds.Store {
            override fun get(key: String) = values[key]
            override fun put(key: String, value: String?) { values[key] = value }
        })
        val engine = WatchGatewayRegistrations(ids)
        engine.start("pending-gateway")
        engine.changed("not-ready", "recovering")
        assertEquals("pending-gateway", ids.gateway())
        engine.changed("current-gateway", "registered")
        assertEquals("urn:uuid:current-gateway", ids.sipInstance())
        assertEquals("pbx-device", ids.pbx())
        engine.stop()
        assertNull(values[GatewayDeviceIds.KEY_GATEWAY])
        val next = WatchGatewayRegistrations(ids)
        next.start("next-gateway")
        engine.changed("retired", "registered")
        next.changed("", "registered")
        assertEquals("next-gateway", ids.gateway())
    }

    @Test
    fun gatewayRetryIsNotLostAfterThePbxAcceptedTheToken() {
        gatewayReady = false
        assertFalse(sync.run())
        assertTrue(store.pushSyncPending)
        assertEquals(token, store.pushToken)
        gatewayReady = true
        assertTrue(sync.run())
        assertEquals(2, calls.count { it == "gateway delivery-1" })
        assertFalse(store.pushSyncPending)
    }

    @Test
    fun duplicateDeliveryIsHarmlessAndRotationUsesTheSameDevice() {
        assertTrue(sync.run())
        assertTrue(sync.run())
        token = "delivery-2"
        assertTrue(sync.run())
        assertEquals(listOf("pbx pbx-device delivery-1", "pbx pbx-device delivery-2"), calls.filter { it.startsWith("pbx") })
        assertEquals("delivery-2", store.pushToken)
        assertFalse(store.pushSyncPending)
    }

    @Test
    fun aRemovedDeviceNeverReregisters() {
        pbxFailure = PbxApiClient.HttpException(404, "device gone")
        assertTrue(sync.run())
        assertTrue(store.needsPairing)
        assertTrue(sync.run())
        assertEquals(listOf("fetch", "pbx pbx-device delivery-1"), calls)
        assertNull(store.pushToken)
    }

    @Test
    fun noDeviceNoSessionOrSignedOutStopsBeforeFirebase() {
        store.pbxDeviceId = null
        assertTrue(sync.run())
        store.pbxDeviceId = "pbx-device"
        store.gatewayToken = null
        assertTrue(sync.run())
        store.wipe()
        assertTrue(sync.run())
        assertFalse(store.pushSyncPending)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun updateQueuedWhileSigningOutCannotRestoreCredentials() = runTest {
        val locked = CompletableDeferred<Unit>()
        val unlock = CompletableDeferred<Unit>()
        val signingOut = async(start = CoroutineStart.UNDISPATCHED) {
            WatchAccountChanges.serialized {
                locked.complete(Unit)
                unlock.await()
                store.wipe()
            }
        }
        locked.await()
        val update = async(start = CoroutineStart.UNDISPATCHED) {
            WatchAccountChanges.serialized { sync.run() }
        }
        unlock.complete(Unit)
        signingOut.await()
        assertTrue(update.await())
        assertTrue(calls.isEmpty())
        assertNull(store.account())
        assertNull(store.pushToken)
    }
}
