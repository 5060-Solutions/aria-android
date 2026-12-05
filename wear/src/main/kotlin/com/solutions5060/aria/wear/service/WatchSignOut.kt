package com.solutions5060.aria.wear.service

import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.watch.WatchPairingState
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchPbxAuth
import com.solutions5060.aria.wear.glance.GlanceUpdates
import com.solutions5060.aria.wear.status.WatchStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object WatchSignOut {
    private const val TAG = "WatchSignOut"

    /** Unregisters this watch from the PBX and the gateway, tells the phone, then wipes. Every step is best effort. */
    suspend fun signOut(context: Context) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val store = WatchAccountStore(appContext)
        val held = store.heldGeneration

        val account = store.account()
        val deviceId = store.pbxDeviceId
        if (account != null && deviceId != null) {
            try {
                val client = PbxApiClient(account.apiUrl)
                WatchPbxAuth(store, { client }) { }.withAuth { client.unregisterDevice(it, deviceId) }
            } catch (e: Exception) {
                Log.w(TAG, "PBX unregister failed: ${e.javaClass.simpleName}")
            }
        }
        WatchEngine.current()?.let { GatewayDeviceIds.of(appContext).unregister(it) }

        try {
            WatchPhoneLink.phoneNodeId(appContext)?.let { node ->
                val state = WatchPairingState(held ?: 0L, false)
                WatchPhoneLink.send(appContext, node, WatchPaths.WATCH_SIGNED_OUT, state.toBytes())
            }
        } catch (e: Exception) {
            Log.w(TAG, "The phone was not told: ${e.javaClass.simpleName}")
        }

        // A replayed pair message for the account just left must not bring it back.
        if (held != null) store.lastUnpairedGeneration = maxOf(store.lastUnpairedGeneration, held)
        wipe(appContext)
    }

    /** Local only: drops the engine, the account and every credential, and clears notifications. */
    fun wipe(context: Context) {
        val appContext = context.applicationContext
        WatchEngine.reset()
        WatchAccountStore(appContext).wipe()
        appContext.getSystemService(NotificationManager::class.java)?.cancelAll()
        // The glance lives in the prefs file the wipe cleared; the tile and complication must not keep the old counts.
        GlanceUpdates.request(appContext)
        WatchStatus.refresh(appContext)
    }
}
