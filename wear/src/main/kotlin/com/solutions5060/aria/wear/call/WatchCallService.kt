package com.solutions5060.aria.wear.call

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the process (and the microphone) alive for the length of one call, and
 * shows it as an ongoing activity with the call's chip. Started only by the
 * call manager's StartForeground; it follows the call itself from then on,
 * updating its notification and stopping when the call ends: never outside a call.
 */
class WatchCallService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watch: Job? = null

    /** The foreground types last given; the microphone joins once the user grants it mid-call. */
    private var shownTypes = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground comes first, every time: a service started with startForegroundService
        // that stops without it crashes the app, however fast the call ended.
        val call = WatchCallManager.call.value
        try {
            shownTypes = types()
            ServiceCompat.startForeground(this, ID, notification(call), shownTypes)
            foreground = true
        } catch (e: Exception) {
            Log.w(TAG, "Could not run in the foreground: ${e.javaClass.simpleName}")
            if (!foreground) {
                stopSelf()
                WatchCallManager.onForegroundRefused()
                return START_NOT_STICKY
            }
        }
        if (call == null || !call.isLive) {
            stop()
            return START_NOT_STICKY
        }
        if (watch == null) watch = scope.launch { follow() }
        return START_NOT_STICKY
    }

    /** Updates the chip as the call changes (connected, held) and leaves when it ends. */
    private suspend fun follow() {
        WatchCallManager.call.collect { call ->
            if (call == null || !call.isLive) {
                stop()
                return@collect
            }
            try {
                val types = types()
                if (types != shownTypes) {
                    shownTypes = types
                    ServiceCompat.startForeground(this, ID, notification(call), types)
                } else {
                    getSystemService(NotificationManager::class.java)?.notify(ID, notification(call))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not update the call notification: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    override fun onDestroy() {
        foreground = false
        scope.cancel()
        super.onDestroy()
    }

    private fun types(): Int {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (mic) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return types
    }

    private fun notification(call: WatchCall?): Notification {
        val name = call?.let { IncomingCallNotification.title(this, it) } ?: getString(R.string.wear_call_ended)
        val open = PendingIntent.getActivity(this, 0, WatchCallActivity.intent(this), FLAGS)
        val end = PendingIntent.getBroadcast(this, 1, CallActionReceiver.intent(this, CallActionReceiver.ACTION_HANGUP), FLAGS)
        val person = Person.Builder().setName(name).setImportant(true).build()
        val builder = NotificationCompat.Builder(this, WatchNotifications.CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(name)
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(person, end))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
        val status = Status.Builder().apply {
            // The stopwatch counts from the connect time, on the elapsed-realtime clock.
            val connected = call?.connectedAtElapsed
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
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        /** The service has called startForeground and not stopped since. */
        @Volatile
        private var foreground = false

        /** Starts the service for the current call; once running it follows the call by itself. */
        fun start(context: Context) {
            if (foreground) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, WatchCallService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Could not start the call service: ${e.javaClass.simpleName}")
                WatchCallManager.onForegroundRefused()
            }
        }

        /**
         * Stops the service once it is in the foreground. A start still on its way is left
         * alone: its onStartCommand goes to the foreground first, then sees the call is over and stops.
         */
        fun stop(context: Context) {
            if (foreground) context.stopService(Intent(context, WatchCallService::class.java))
        }
    }
}
