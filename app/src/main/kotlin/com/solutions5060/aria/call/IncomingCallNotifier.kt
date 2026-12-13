package com.solutions5060.aria.call

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import com.solutions5060.aria.AriaApplication
import com.solutions5060.aria.R

/**
 * The single incoming-call UI outside the app: a call-style notification with
 * a full-screen intent, posted when Telecom calls
 * [android.telecom.Connection.onShowIncomingCallUi].
 *
 * The full-screen intent only opens the ringing call screen; it never answers
 * on its own, because on a locked phone the system fires it without the user
 * touching anything. Answering takes the explicit Answer action.
 */
object IncomingCallNotifier {

    private const val TAG = "IncomingCallNotifier"
    private const val NOTIFICATION_ID = 1001

    const val ACTION_SHOW_INCOMING = "com.solutions5060.aria.SHOW_INCOMING_CALL"
    const val ACTION_ANSWER = "com.solutions5060.aria.ANSWER_CALL"
    const val ACTION_DECLINE = "com.solutions5060.aria.DECLINE_CALL"

    /**
     * Posts the incoming-call notification. [waiting] means the user is
     * already on another call: the alert sounds once instead of insistently,
     * and the app does not ring over the call in progress.
     */
    fun show(
        context: Context,
        recordKey: String,
        callerName: String,
        callToken: String,
        waiting: Boolean = false,
        verification: String? = null,
        /** The caller's company directory photo, when it is already on the device. */
        photo: Bitmap? = null,
        /**
         * The line under the caller's name, e.g. "Your call is coming back". CallStyle titles the
         * notification with the caller, so this goes in the text; null keeps the name there.
         */
        text: String? = null,
    ) {
        val fullScreen = activityIntent(context, ACTION_SHOW_INCOMING, callToken, requestCode = 0)
        val answer = activityIntent(context, ACTION_ANSWER, callToken, requestCode = 1)
        val decline = PendingIntent.getBroadcast(
            context,
            2,
            Intent(context, CallActionReceiver::class.java).apply {
                action = ACTION_DECLINE
                putExtra(CallManager.EXTRA_CALL_TOKEN, callToken)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val caller = Person.Builder()
            .setName(callerName)
            .setIcon(photo?.let { IconCompat.createWithBitmap(it) })
            .setImportant(true)
            .build()
        val notification = NotificationCompat.Builder(context, AriaApplication.CHANNEL_INCOMING_CALL)
            .setSmallIcon(R.drawable.ic_phone)
            .setContentTitle(context.getString(if (waiting) R.string.notif_call_waiting else R.string.notif_incoming_call))
            .setContentText(text ?: callerName)
            // Whether the network verified the caller ID, when the user asked to see it.
            .setSubText(verification)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .setOngoing(true)
            .setAutoCancel(false)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, decline, answer))
            .setGroup(recordKey)
            .build()
        // Ring until answered, declined or cancelled; the channel carries the
        // ringtone. Not over a call in progress, where it would drown it out.
        if (!waiting) notification.flags = notification.flags or Notification.FLAG_INSISTENT

        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !manager.canUseFullScreenIntent()) {
            // Android 14+ can withhold full-screen intents: the call then
            // shows as a heads-up notification, whose Answer and Decline still
            // work. The app asks the user to allow it (see CallAlertSetup).
            Log.w(TAG, "Full-screen intents not allowed; the call shows as a heads-up notification")
        }
        try {
            // With notifications denied this is dropped silently, not thrown.
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Cannot post incoming-call notification: $e")
        }
        // Ring from the app when that notification cannot, unless a call is
        // already up: the notification and the call screen show this one.
        if (!waiting) IncomingRinger.startIfNeeded(context)
    }

    /** Removes the notification and stops any ringing: on answer, decline and end. */
    fun cancel(context: Context) {
        IncomingRinger.stop()
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    private fun activityIntent(context: Context, action: String, callToken: String, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            // The lock-screen call activity: Answer opens it without unlocking.
            Intent(context, CallActivity::class.java).apply {
                this.action = action
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                putExtra(CallManager.EXTRA_CALL_TOKEN, callToken)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
