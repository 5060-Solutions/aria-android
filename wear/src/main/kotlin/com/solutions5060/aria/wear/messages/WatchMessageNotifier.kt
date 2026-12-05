package com.solutions5060.aria.wear.messages

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.solutions5060.aria.messaging.DraftKeys
import com.solutions5060.aria.messaging.MessageNumbers
import com.solutions5060.aria.messaging.MessagingRepository
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.WatchNotifications
import com.solutions5060.aria.wear.WatchScope
import com.solutions5060.aria.wear.WearMainActivity
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * A text arriving: the gateway's `{type: "sms", tenant_id, did_id, remote_number, message_id}` push
 * becomes a notification on the Messages channel with a Reply action that sends without opening
 * the app. The push carries ids only, so the notification does not show the text.
 */
object WatchMessageNotifier {
    private const val TAG = "WatchMessageNotifier"
    private const val SENT_SHOWN_MS = 4_000L
    private const val MAX_ID_LENGTH = 64

    /** Extras on the notification's intent: open this conversation. */
    const val EXTRA_THREAD_DID = "com.solutions5060.aria.wear.extra.THREAD_DID"
    const val EXTRA_THREAD_NUMBER = "com.solutions5060.aria.wear.extra.THREAD_NUMBER"

    /** One notification send at a time, so two quick replies keep their order. */
    private val sendLock = Any()

    /** True when [data] is an SMS push for this account (fails closed: no saved tenant means no match). */
    fun accepts(data: Map<String, String>, tenantId: String?): Boolean =
        data["type"] == "sms" &&
            !tenantId.isNullOrEmpty() &&
            data["tenant_id"].orEmpty().equals(tenantId, ignoreCase = true)

    /** The inbox id and remote number a push or an intent names, or null when either is missing or malformed. */
    fun thread(data: Map<String, String>): Pair<String, String>? =
        thread(data["did_id"], data["remote_number"])

    fun thread(didId: String?, number: String?): Pair<String, String>? {
        val did = didId?.trim().orEmpty()
        val remote = number?.trim().orEmpty()
        if (did.isEmpty() || did.length > MAX_ID_LENGTH || !MessageNumbers.isRemoteNumber(remote)) return null
        return did to remote
    }

    /**
     * Handles a push: true when it was an SMS push (posted or dropped on purpose), false when it
     * is something else. A push for another tenant than the signed-in one is dropped.
     */
    fun handlePush(context: Context, data: Map<String, String>): Boolean {
        if (data["type"] != "sms") return false
        val appContext = context.applicationContext
        if (!accepts(data, WatchAccountStore(appContext).tenantId())) {
            Log.w(TAG, "SMS push for another account ignored")
            return true
        }
        val (didId, number) = thread(data) ?: run {
            Log.w(TAG, "Malformed SMS push ignored")
            return true
        }
        post(appContext, didId, number, appContext.getString(R.string.wear_message_notification), withReply = true, timeoutMs = null)
        return true
    }

    /** Takes down the notification for a conversation once it is open. */
    fun cancel(context: Context, didId: String, number: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(notificationId(didId, number))
    }

    internal fun notificationId(didId: String, number: String) = "$didId|$number".hashCode()

    /** Sends [text] from the notification's Reply action, then shows what happened in the same notification. */
    internal fun replyFromNotification(context: Context, didId: String, number: String, text: String) {
        val problem = QuickReplies.problem(text, optedOut = false)
        if (problem != null) {
            post(context, didId, number, context.getString(R.string.wear_message_failed, context.getString(problem)), withReply = true, timeoutMs = null)
            return
        }
        synchronized(sendLock) {
            val drafts = DraftKeys(PrefsMessageStore(context))
            try {
                val repository = MessagingRepository(WatchApi.client(context), WatchApi.auth(context))
                repository.send(didId, number, text.trim(), emptyList(), drafts.current(didId, number))
                drafts.renew(didId, number)
                post(context, didId, number, context.getString(R.string.wear_message_sent), withReply = false, timeoutMs = SENT_SHOWN_MS)
            } catch (e: Exception) {
                val reason = if (e is PbxApiClient.HttpException) {
                    if (DraftKeys.isDefinite(e.code)) drafts.renew(didId, number)
                    e.message?.takeIf { it != "HTTP ${e.code}" }
                } else {
                    null
                }
                Log.w(TAG, "Reply not sent: ${e.javaClass.simpleName}")
                val shown = reason?.let { context.getString(R.string.wear_message_failed, it) }
                    ?: context.getString(R.string.wear_message_failed_generic)
                post(context, didId, number, shown, withReply = true, timeoutMs = null)
            }
        }
    }

    private fun post(context: Context, didId: String, number: String, text: String, withReply: Boolean, timeoutMs: Long?) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val id = notificationId(didId, number)
        val open = PendingIntent.getActivity(
            context,
            id,
            Intent(context, WearMainActivity::class.java)
                .putExtra(EXTRA_THREAD_DID, didId)
                .putExtra(EXTRA_THREAD_NUMBER, number)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, WatchNotifications.CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(PhoneFormat.display(number))
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            // Who texted is personal: hide it on a locked screen.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, WatchNotifications.CHANNEL_MESSAGES)
                    .setSmallIcon(R.drawable.ic_launcher_monochrome)
                    .setContentTitle(context.getString(R.string.wear_message_notification))
                    .build(),
            )
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
        if (timeoutMs != null) builder.setTimeoutAfter(timeoutMs)
        // A short code cannot be replied to.
        if (withReply && !MessageNumbers.isShortCode(number)) {
            val input = RemoteInput.Builder(ReplyInput.KEY).setLabel(context.getString(R.string.wear_reply)).build()
            val send = PendingIntent.getBroadcast(
                context,
                id,
                MessageReplyReceiver.intent(context, didId, number),
                // RemoteInput fills the intent in, so it must be mutable.
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            val action = NotificationCompat.Action.Builder(R.drawable.ic_launcher_monochrome, context.getString(R.string.wear_reply), send)
                .addRemoteInput(input)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false)
                .build()
            builder.addAction(action)
        }
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(id, builder.build())
        } catch (e: SecurityException) {
            Log.w(TAG, "Message notification refused")
        }
    }
}

/** Receives the Reply action of a message notification. Not exported. */
class MessageReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(ReplyInput.KEY)?.toString() ?: return
        val (didId, number) = WatchMessageNotifier.thread(
            intent.getStringExtra(WatchMessageNotifier.EXTRA_THREAD_DID),
            intent.getStringExtra(WatchMessageNotifier.EXTRA_THREAD_NUMBER),
        ) ?: return
        val appContext = context.applicationContext
        val pending = goAsync()
        WatchScope.scope.launch(Dispatchers.IO) {
            try {
                WatchMessageNotifier.replyFromNotification(appContext, didId, number, text)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        fun intent(context: Context, didId: String, number: String): Intent =
            Intent(context, MessageReplyReceiver::class.java)
                .putExtra(WatchMessageNotifier.EXTRA_THREAD_DID, didId)
                .putExtra(WatchMessageNotifier.EXTRA_THREAD_NUMBER, number)
    }
}
