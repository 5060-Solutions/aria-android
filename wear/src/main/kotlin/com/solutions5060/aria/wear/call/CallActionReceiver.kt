package com.solutions5060.aria.wear.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Decline from the ring and End from the ongoing-call notification. Not exported. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WatchCallManager.init(context)
        when (intent.action) {
            ACTION_DECLINE -> WatchCallManager.decline()
            ACTION_HANGUP -> WatchCallManager.hangup()
        }
    }

    companion object {
        const val ACTION_DECLINE = "com.solutions5060.aria.wear.action.DECLINE"
        const val ACTION_HANGUP = "com.solutions5060.aria.wear.action.HANGUP"

        fun intent(context: Context, action: String): Intent =
            Intent(context, CallActionReceiver::class.java).setAction(action)
    }
}
