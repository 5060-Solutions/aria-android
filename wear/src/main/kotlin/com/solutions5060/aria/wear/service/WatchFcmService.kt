package com.solutions5060.aria.wear.service

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.watch.WatchPairResult
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.wear.WatchScope
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchPbxAuth
import com.solutions5060.aria.wear.account.WatchRegistration
import com.solutions5060.aria.wear.account.WatchRegistrationResult
import com.solutions5060.aria.wear.call.CallPush
import com.solutions5060.aria.wear.call.WatchCallManager
import com.solutions5060.aria.wear.messages.WatchMessageNotifier
import com.solutions5060.aria.wear.status.WatchStatus
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** The current FCM token, asked of Firebase first and falling back to the last one seen. */
internal object WatchPush {
    private const val TIMEOUT_SECS = 10L

    fun currentToken(context: Context): String {
        val store = WatchAccountStore(context)
        val fresh = try {
            Tasks.await(FirebaseMessaging.getInstance().token, TIMEOUT_SECS, TimeUnit.SECONDS)
        } catch (e: Exception) {
            Log.w("WatchPush", "Could not get the FCM token: ${e.javaClass.simpleName}")
            null
        }
        if (!fresh.isNullOrEmpty()) {
            store.pushToken = fresh
            return fresh
        }
        return store.pushToken.orEmpty()
    }
}

/** Receives Firebase tokens and pushes: a call push rings the watch, a text push posts a notification. */
class WatchFcmService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        // Neither the data nor the token is logged: the token is a secret.
        if (WatchMessageNotifier.handlePush(applicationContext, message.data)) return
        val hasAccount = WatchAccountStore(applicationContext).account() != null
        val push = CallPush.forWatch(message.data, hasAccount) ?: run {
            if (!hasAccount) Log.i(TAG, "Push ignored: the watch is not set up")
            return
        }
        Log.i(TAG, "Incoming call push")
        // Rings first, then builds the engine; this is Firebase's background thread, so blocking is fine.
        WatchCallManager.onPush(applicationContext, push)
    }

    override fun onNewToken(token: String) {
        val appContext = applicationContext
        WatchScope.scope.launch { updateToken(appContext, token) }
    }

    private fun updateToken(context: Context, token: String) {
        val store = WatchAccountStore(context)
        store.pushToken = token
        val account = store.account() ?: return
        val deviceId = store.pbxDeviceId
        val ids = GatewayDeviceIds.of(context)
        if (deviceId == null || store.gatewayToken == null) {
            // The watch was waiting for a token: finish the registration and tell the phone.
            finishRegistration(context, store)
            return
        }
        try {
            val client = PbxApiClient(account.apiUrl)
            WatchPbxAuth(store, { client }) { WatchStatus.markNeedsPairing(context) }
                .withAuth { client.updatePushToken(it, deviceId, token) }
        } catch (e: Exception) {
            Log.w(TAG, "PBX push token update failed: ${e.javaClass.simpleName}")
        }
        val engine = WatchEngine.current() ?: WatchEngine.ensureEngine(context) ?: return
        try {
            WatchEngine.withAuthRetry(context) { ids.updatePushToken(engine, token) }
        } catch (e: Exception) {
            Log.w(TAG, "Gateway push token update failed: ${e.javaClass.simpleName}")
        }
        WatchStatus.refresh(context)
    }

    private fun finishRegistration(context: Context, store: WatchAccountStore) {
        val generation = store.heldGeneration ?: return
        val result = WatchRegistration.of(context).register()
        WatchStatus.refresh(context)
        val registered = result as? WatchRegistrationResult.Registered ?: return
        val reply = WatchPairResult(generation, registered.pbxDeviceId, null)
        try {
            WatchPhoneLink.phoneNodeId(context)?.let {
                WatchPhoneLink.send(context, it, WatchPaths.PAIR_RESULT, reply.toBytes())
            }
        } catch (e: Exception) {
            Log.w(TAG, "The phone was not told: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "WatchFcmService"
    }
}
