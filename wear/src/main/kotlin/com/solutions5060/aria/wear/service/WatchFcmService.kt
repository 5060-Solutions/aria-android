package com.solutions5060.aria.wear.service

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.call.CallPush
import com.solutions5060.aria.wear.call.WatchCallManager
import com.solutions5060.aria.wear.messages.WatchMessageNotifier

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
        // The worker fetches the latest installation token itself. It never travels in work data.
        WatchPush.schedule(applicationContext, replace = true)
    }

    private companion object {
        const val TAG = "WatchFcmService"
    }
}
