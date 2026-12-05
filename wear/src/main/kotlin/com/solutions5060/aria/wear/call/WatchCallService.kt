package com.solutions5060.aria.wear.call

import android.Manifest
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.WatchNotifications

/**
 * Keeps the process (and the microphone) alive for the length of one call, and
 * shows it as an ongoing activity with the call's chip. Started only by the
 * call manager's StartForeground and stopped by its StopForeground: never
 * outside a call.
 */
class WatchCallService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val call = WatchCallManager.call.value
        if (intent?.action == ACTION_STOP || call == null || !call.isLive) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(this, ID, notification(call), types())
        } catch (e: Exception) {
            // Started from the background or without the permissions: the call goes on without the service.
            Log.w(TAG, "Could not run in the foreground: ${e.javaClass.simpleName}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun types(): Int {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (mic) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return types
    }

    private fun notification(call: WatchCall): android.app.Notification {
        val name = IncomingCallNotification.title(this, call)
        val open = PendingIntent.getActivity(this, 0, WatchCallActivity.intent(this), FLAGS)
        val end = PendingIntent.getBroadcast(this, 1, CallActionReceiver.intent(this, CallActionReceiver.ACTION_HANGUP), FLAGS)
        val person = Person.Builder().setName(name).setImportant(true).build()
        val builder = NotificationCompat.Builder(this, WatchNotifications.CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(name)
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(person, end))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setContentIntent(open)
        val status = Status.Builder().apply {
            // The stopwatch counts from the connect time, on the elapsed-realtime clock.
            val connected = call.connectedAtElapsed
            addTemplate(if (connected != null) "#name# #time#" else "#name#")
            addPart("name", Status.TextPart(name))
            if (connected != null) addPart("time", Status.StopwatchPart(connected))
        }.build()
        OngoingActivity.Builder(this, ID, builder)
            .setStaticIcon(R.drawable.ic_launcher_monochrome)
            .setTouchIntent(open)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setStatus(status)
            .build()
            .apply(this)
        return builder.build()
    }

    companion object {
        private const val TAG = "WatchCallService"
        const val ID = 8102
        private const val ACTION_STOP = "com.solutions5060.aria.wear.action.STOP_CALL_SERVICE"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        /** Starts (or refreshes) the service for the current call. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, WatchCallService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Could not start the call service: ${e.javaClass.simpleName}")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WatchCallService::class.java))
        }
    }
}
