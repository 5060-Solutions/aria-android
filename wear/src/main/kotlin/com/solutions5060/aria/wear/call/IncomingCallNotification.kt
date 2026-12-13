package com.solutions5060.aria.wear.call

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import androidx.core.content.ContextCompat
import com.solutions5060.aria.originate.OriginateCall
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.directory.WatchDirectory
import com.solutions5060.aria.wear.WatchNotifications
import com.solutions5060.aria.wear.WearMainActivity
import java.util.concurrent.atomic.AtomicInteger

/**
 * The ring: a full-screen call notification with Answer and Decline only (no
 * "answer on phone"), insistent until the call is answered, declined or gone.
 * Also the missed-call notification.
 */
object IncomingCallNotification {
    const val ID = 8101

    /** The watch's own move, answered with no ring: its own id, so stopping a ring never cancels it. */
    private const val MOVED_HERE_ID = 8102
    private const val MISSED_ID_BASE = 8200
    private val missedIds = AtomicInteger(0)

    private const val REQUEST_SHOW = 1
    private const val REQUEST_ANSWER = 2
    private const val REQUEST_DECLINE = 3
    private const val REQUEST_MISSED = 4
    private const val REQUEST_MOVED_HERE = 5
    private const val REQUEST_HANG_UP = 6

    /**
     * What the ring shows as the caller: "Your call to …" for an originate ring, else the company
     * directory's name for a colleague, else the name the network sent, else the number.
     */
    fun title(context: Context, call: WatchCall): String = call.originate?.let {
        context.getString(R.string.wear_your_call_to, OriginateCall.shownNumber(it.to))
    } ?: companyName(context, call.remote)
        ?: call.remoteName ?: PhoneFormat.display(call.remote).ifBlank { context.getString(R.string.wear_unknown_caller) }

    private fun companyName(context: Context, remote: String): String? =
        WatchDirectory.match(context, remote)?.displayName?.takeIf { it.isNotBlank() }

    /**
     * Posted even without POST_NOTIFICATIONS: a self-managed call's CallStyle ring is
     * exempt from it. If the system still drops it, the call screen is brought up directly.
     */
    fun show(context: Context, call: WatchCall) {
        val name = title(context, call)
        // A colleague's photo, when the watch has it already.
        val photo = WatchDirectory.match(context, call.remote)?.takeIf { call.originate == null }
            ?.let { WatchDirectory.cachedBitmap(context, it) }
        val person = Person.Builder()
            .setName(name)
            .setIcon(photo?.let { IconCompat.createWithBitmap(it) })
            .setImportant(true)
            .build()
        val screen = PendingIntent.getActivity(
            context, REQUEST_SHOW, WatchCallActivity.intent(context), FLAGS,
        )
        val answer = PendingIntent.getActivity(
            context, REQUEST_ANSWER, WatchCallActivity.intent(context, WatchCallActivity.ACTION_ANSWER), FLAGS,
        )
        val decline = PendingIntent.getBroadcast(
            context, REQUEST_DECLINE, CallActionReceiver.intent(context, CallActionReceiver.ACTION_DECLINE), FLAGS,
        )
        val notification = NotificationCompat.Builder(context, WatchNotifications.CHANNEL_INCOMING)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(name)
            .setContentText(context.getString(if (call.returning) R.string.wear_call_coming_back else R.string.wear_incoming_call))
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(person, decline, answer))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
            // A backstop: the call manager stops the ring well before this.
            .setTimeoutAfter(WatchCallManager.RING_TIMEOUT_MS + RING_BACKSTOP_MS)
            .build()
        // Rings and vibrates until canceled, as a phone call does.
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        try {
            manager(context)?.notify(ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Ring not posted: ${e.javaClass.simpleName}")
        }
        if (!canNotify(context)) WatchCallActivity.show(context)
    }

    fun cancel(context: Context) {
        manager(context)?.cancel(ID)
    }

    /**
     * The watch's own move, answered with no ring: a silent call notification whose full-screen
     * intent brings the call screen up when the system refuses to start it from the background
     * (FCM or the Data Layer). Canceled when the call screen shows or the call ends.
     */
    fun showMovedHere(context: Context, call: WatchCall) {
        val name = title(context, call)
        val person = Person.Builder().setName(name).setImportant(true).build()
        val screen = PendingIntent.getActivity(context, REQUEST_MOVED_HERE, WatchCallActivity.intent(context), FLAGS)
        val hangUp = PendingIntent.getBroadcast(
            context, REQUEST_HANG_UP, CallActionReceiver.intent(context, CallActionReceiver.ACTION_HANGUP), FLAGS,
        )
        val notification = NotificationCompat.Builder(context, WatchNotifications.CHANNEL_INCOMING)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(name)
            .setContentText(context.getString(R.string.wear_moving_here))
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(person, hangUp))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            // No sound and no vibration: the user asked for this call.
            .setSilent(true)
            .setOngoing(true)
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
            .setTimeoutAfter(WatchCallManager.RING_TIMEOUT_MS)
            .build()
        try {
            manager(context)?.notify(MOVED_HERE_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Move notification not posted: ${e.javaClass.simpleName}")
        }
    }

    fun cancelMovedHere(context: Context) {
        manager(context)?.cancel(MOVED_HERE_ID)
    }

    /** The missed-call notification's title: a ring turned away busy says it came during another call. */
    fun missedTitle(onAnotherCall: Boolean): Int =
        if (onAnotherCall) R.string.wear_missed_while_on_another_call else R.string.wear_missed_call

    fun postMissed(context: Context, remote: String, remoteName: String?, onAnotherCall: Boolean = false) {
        if (!canNotify(context)) return
        val open = PendingIntent.getActivity(
            context,
            REQUEST_MISSED,
            Intent(context, WearMainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            FLAGS,
        )
        val who = companyName(context, remote) ?: remoteName ?: PhoneFormat.display(remote).ifBlank { context.getString(R.string.wear_unknown_caller) }
        val notification = NotificationCompat.Builder(context, WatchNotifications.CHANNEL_MISSED)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(missedTitle(onAnotherCall)))
            .setContentText(who)
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager(context)?.notify(MISSED_ID_BASE + missedIds.getAndIncrement() % 50, notification)
    }

    private fun canNotify(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun manager(context: Context): NotificationManager? = context.getSystemService(NotificationManager::class.java)

    private const val TAG = "IncomingCallNotification"
    private const val RING_BACKSTOP_MS = 15_000L
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
}
