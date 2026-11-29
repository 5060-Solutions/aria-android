package com.solutions5060.aria.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles the call notifications' Decline and Hang up actions. Neither needs
 * UI, so they do not go through the activity. Not exported: only our own
 * PendingIntents can reach it.
 */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            IncomingCallNotifier.ACTION_DECLINE -> CallManager.reject(intent.getStringExtra(CallManager.EXTRA_CALL_TOKEN))
            OngoingCallNotification.ACTION_HANG_UP ->
                // The call the notification names, not whichever is on screen: with call waiting that may be the ringing one.
                intent.getStringExtra(OngoingCallNotification.EXTRA_CALL_KEY)?.let { CallManager.hangup(it) }
        }
    }
}
