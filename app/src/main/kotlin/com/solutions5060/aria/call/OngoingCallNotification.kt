package com.solutions5060.aria.call

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import com.solutions5060.aria.AriaApplication
import com.solutions5060.aria.R

/**
 * The notification of a call in progress, which is also the foreground
 * service's: a call-style notification with a Hang up action and a running
 * chronometer. Android gives it the status-bar call chip and shows it on the
 * lock screen; on Android 16 and later it asks to be a promoted ongoing
 * notification (a Live Update).
 */
object OngoingCallNotification {

    private const val TAG = "OngoingCallNotification"
    const val NOTIFICATION_ID = 2001
    const val ACTION_HANG_UP = "com.solutions5060.aria.HANG_UP_CALL"
    const val EXTRA_CALL_KEY = "call_key"

    /** `Notification.EXTRA_REQUEST_PROMOTED_ONGOING`, API 36; the literal keeps older compile classpaths working. */
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

    /** Whether a build for [sdkInt] asks for promotion: Android 16 (API 36) and later. */
    internal fun requestsPromotion(sdkInt: Int): Boolean = sdkInt >= Build.VERSION_CODES.BAKLAVA

    /**
     * The call the notification is about: a connected one (the one talking, else one on hold, the
     * oldest first), else one being dialled. Never a call that is only ringing, so call waiting
     * leaves the notification on the call in progress.
     */
    fun pick(calls: List<CallUiState>): CallUiState? {
        val live = calls.filter { it.phase != CallPhase.ENDED && it.phase != CallPhase.INCOMING }
        val connected = live.filter { it.connectedAtElapsed != null }.sortedBy { it.connectedAtElapsed }
        return connected.firstOrNull { it.phase == CallPhase.ACTIVE } ?: connected.firstOrNull() ?: live.firstOrNull()
    }

    /**
     * Builds the notification for the call with [callerName]. [connectedAtWallMillis] starts the
     * chronometer when the call is connected; null shows no timer yet (still dialling).
     */
    fun build(context: Context, callerName: String, connectedAtWallMillis: Long?, callKey: String? = null): Notification {
        // The call screen alone, so tapping this on a locked phone shows the
        // call without unlocking into the rest of the app.
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, CallActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hangUp = PendingIntent.getBroadcast(
            context,
            3,
            Intent(context, CallActionReceiver::class.java).setAction(ACTION_HANG_UP)
                .putExtra(EXTRA_CALL_KEY, callKey),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val caller = Person.Builder().setName(callerName).setImportant(true).build()
        val builder = NotificationCompat.Builder(context, AriaApplication.CHANNEL_ACTIVE_CALL)
            .setSmallIcon(R.drawable.ic_phone)
            .setContentTitle(callerName)
            .setContentText(context.getString(R.string.notif_in_call_with, callerName))
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(caller, hangUp))
        if (connectedAtWallMillis != null) {
            builder.setUsesChronometer(true).setShowWhen(true).setWhen(connectedAtWallMillis)
        }
        if (requestsPromotion(Build.VERSION.SDK_INT)) {
            builder.addExtras(android.os.Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        }
        return builder.build()
    }

    /** Re-posts the notification of the running call service, e.g. when the call connects. */
    fun refresh(context: Context, callerName: String, connectedAtWallMillis: Long?, callKey: String? = null) {
        // Without the service the notification would outlive the call: nothing removes it.
        if (!com.solutions5060.aria.service.IncomingCallService.isRunning()) return
        try {
            context.getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, build(context, callerName, connectedAtWallMillis, callKey))
        } catch (e: SecurityException) {
            Log.w(TAG, "Cannot update the in-call notification: $e")
        }
    }
}
