package com.solutions5060.aria.watch

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import com.solutions5060.aria.AppLanguage
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.MainActivity
import com.solutions5060.aria.R
import com.solutions5060.aria.service.DiagLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Not now" answers, kept in the pairing prefs file (not secret; survives sign-out). */
class PrefsWatchSetupDismissals(private val prefs: SharedPreferences) : WatchSetupDismissals {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE),
    )

    override fun dismissed(): Set<String> = prefs.getStringSet(KEY, null)?.toSet() ?: emptySet()

    override fun dismiss(nodeId: String) {
        // A copy: the set getStringSet returns must not be changed in place.
        val updated = dismissed() + nodeId
        prefs.edit { putStringSet(KEY, updated) }
    }

    private companion object {
        const val FILE = "aria_watch_pairing"
        const val KEY = "setup_dismissed_nodes"
    }
}

/** "Set up watches automatically", kept in the pairing prefs file; on until the user turns it off. */
class PrefsWatchAutoSetupSetting(private val prefs: SharedPreferences) : WatchAutoSetupSetting {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE),
    )

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY, true))
    override val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    override fun set(enabled: Boolean) {
        prefs.edit { putBoolean(KEY, enabled) }
        _enabled.value = enabled
    }

    internal fun reload() {
        _enabled.value = prefs.getBoolean(KEY, true)
    }

    internal companion object {
        const val FILE = "aria_watch_pairing"
        const val KEY = "auto_setup"
    }
}

/**
 * The connected watches, and which of them have the Aria watch app (capability
 * [WatchPaths.CAPABILITY_WATCH]), kept current by the Data Layer's capability
 * listener while a screen watches it and by the manifest listener service otherwise.
 */
object WatchPresence {
    private val _watches = MutableStateFlow<List<WatchNode>>(emptyList())

    /** Connected watches with Aria. */
    val watches: StateFlow<List<WatchNode>> = _watches.asStateFlow()

    private val _connected = MutableStateFlow<List<WatchNode>>(emptyList())

    /** Every connected watch, with Aria or not. */
    val connected: StateFlow<List<WatchNode>> = _connected.asStateFlow()

    /**
     * Asks the Data Layer again; a failure (no Play services, no Wear OS app) leaves
     * no watch. Then sets up a watch with Aria if automatic setup is on.
     */
    suspend fun refresh(context: Context) {
        val appContext = context.applicationContext
        val link = GmsWatchLink(appContext)
        val withAria = try {
            link.reachableNodes()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            emptyList()
        }
        val connected = try {
            link.connectedNodes()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            emptyList()
        }
        _watches.value = withAria
        // A watch with Aria is connected even when the node list lags behind.
        _connected.value = connected + withAria.filter { w -> connected.none { it.id == w.id } }
        if (withAria.isNotEmpty()) {
            AppScope.scope.launch { WatchPairing.autoSetup(appContext).onWatches(withAria) }
        }
    }

    /** Listens for watches coming and going; call the returned function to stop. */
    fun listen(context: Context): () -> Unit {
        val appContext = context.applicationContext
        val client = Wearable.getCapabilityClient(appContext)
        val listener = CapabilityClient.OnCapabilityChangedListener { _ ->
            AppScope.scope.launch { refresh(appContext) }
        }
        runCatching { client.addListener(listener, WatchPaths.CAPABILITY_WATCH) }
        AppScope.scope.launch { refresh(appContext) }
        return { runCatching { client.removeListener(listener, WatchPaths.CAPABILITY_WATCH) } }
    }
}

/** Opens Aria's Play Store page on a watch, to install it there. */
object WatchInstall {
    private const val PLAY_URI = "market://details?id=com.solutions5060.aria"

    /** True when the watch was asked to open the page. */
    suspend fun openPlayStore(context: Context, nodeId: String): Boolean {
        val appContext = context.applicationContext
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(PLAY_URI)).addCategory(Intent.CATEGORY_BROWSABLE)
        return try {
            withContext(Dispatchers.IO) {
                RemoteActivityHelper(appContext).startRemoteActivity(intent, nodeId).get()
            }
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            DiagLog.log("watch", "Play Store not opened on the watch: ${e.javaClass.simpleName}")
            false
        }
    }
}

/** The "Set up Aria on your watch?" notification and its channel. */
class AndroidWatchSetupNotifier(context: Context) : WatchSetupNotifier {
    private val appContext = context.applicationContext
    private val text get() = AppLanguage.localized(appContext)

    override fun offer(watch: WatchNode) {
        post(
            builder()
                .setContentText(bodyFor(watch))
                .addAction(setUpAction(watch))
                .setAutoCancel(true),
        )
    }

    override fun settingUp(watch: WatchNode) {
        post(
            builder()
                .setContentText(text.getString(R.string.ui_settings_watch_pairing))
                .setProgress(0, 0, true),
        )
    }

    override fun failed(watch: WatchNode, error: WatchPairError?) {
        post(
            builder()
                .setContentTitle(text.getString(R.string.watch_setup_failed_title))
                .setContentText(text.getString(failureText(error)))
                .setStyle(NotificationCompat.BigTextStyle().bigText(text.getString(failureText(error))))
                .addAction(setUpAction(watch, retry = true))
                .setAutoCancel(true),
        )
    }

    override fun cancel() {
        NotificationManagerCompat.from(appContext).cancel(NOTIFICATION_ID)
    }

    /** "Aria is set up on <watch>", after an automatic setup. */
    fun paired(watch: WatchNode) {
        val title = if (watch.displayName.isBlank()) {
            text.getString(R.string.watch_setup_done_generic)
        } else {
            text.getString(R.string.ui_settings_watch_paired, watch.displayName)
        }
        // The lock screen shows the generic line, not the watch's name.
        val public = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_phone)
            .setContentTitle(text.getString(R.string.watch_setup_done_generic))
            .build()
        post(
            builder()
                .setContentTitle(title)
                .setContentText(text.getString(R.string.watch_setup_done_body))
                .setPublicVersion(public)
                .setAutoCancel(true),
        )
    }

    private fun bodyFor(watch: WatchNode): String =
        if (watch.displayName.isBlank()) {
            text.getString(R.string.watch_setup_notification_body_generic)
        } else {
            text.getString(R.string.watch_setup_notification_body, watch.displayName)
        }

    private fun builder(): NotificationCompat.Builder {
        val open = PendingIntent.getActivity(
            appContext,
            0,
            Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // The lock screen shows only the title, not the watch's name.
        val public = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_phone)
            .setContentTitle(text.getString(R.string.watch_setup_notification_title))
            .build()
        return NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_phone)
            .setContentTitle(text.getString(R.string.watch_setup_notification_title))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setOnlyAlertOnce(true)
    }

    private fun setUpAction(watch: WatchNode, retry: Boolean = false): NotificationCompat.Action {
        val intent = Intent(appContext, WatchSetupActionReceiver::class.java)
            .setAction(ACTION_SET_UP)
            .putExtra(EXTRA_NODE_ID, watch.id)
            .putExtra(EXTRA_NODE_NAME, watch.displayName)
        val pending = PendingIntent.getBroadcast(
            appContext,
            watch.id.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val label = text.getString(if (retry) R.string.watch_setup_try_again else R.string.watch_setup_set_up)
        // Pairing hands the account to the watch: never from a locked phone.
        return NotificationCompat.Action.Builder(0, label, pending)
            .setAuthenticationRequired(true)
            .build()
    }

    private fun post(builder: NotificationCompat.Builder) {
        if (!canNotify(appContext)) return
        try {
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, builder.build())
        } catch (e: SecurityException) {
            DiagLog.log("watch", "Watch setup notification not shown: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        const val CHANNEL_ID = "watch_setup"
        const val ACTION_SET_UP = "com.solutions5060.aria.WATCH_SET_UP"
        const val EXTRA_NODE_ID = "watch_node_id"
        const val EXTRA_NODE_NAME = "watch_node_name"
        private const val NOTIFICATION_ID = 7320

        fun createChannel(context: Context) {
            val text = AppLanguage.localized(context)
            val channel = NotificationChannel(
                CHANNEL_ID,
                text.getString(R.string.watch_setup_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = text.getString(R.string.watch_setup_channel_desc) }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        /** POST_NOTIFICATIONS granted (Android 13+), the app's notifications on, and this channel not turned off. */
        fun canNotify(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return false
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return false
            val channel = manager.getNotificationChannel(CHANNEL_ID)
            return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
}

/** The notification's "Set up". Not exported: only our own PendingIntent reaches it. */
class WatchSetupActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AndroidWatchSetupNotifier.ACTION_SET_UP) return
        val nodeId = intent.getStringExtra(AndroidWatchSetupNotifier.EXTRA_NODE_ID) ?: return
        val name = intent.getStringExtra(AndroidWatchSetupNotifier.EXTRA_NODE_NAME).orEmpty()
        val appContext = context.applicationContext
        // Pairing hands the account to the watch: never from a locked phone. Android 12+
        // asks for the unlock before this runs; older versions are checked here, and the
        // app opens instead, where the home card sets the watch up after the unlock.
        if (context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true) {
            runCatching {
                context.startActivity(
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        // The app scope, not goAsync: pairing waits up to a minute for the watch, longer than a
        // receiver may hold on. The notification carries the progress and the result.
        AppScope.scope.launch { WatchPairing.setupRequests(appContext).onSetUpTapped(nodeId, name) }
    }
}

private fun failureText(error: WatchPairError?): Int = when (error) {
    WatchPairError.PLATFORM_UNSUPPORTED -> R.string.ui_settings_watch_failed_platform
    WatchPairError.SIGN_IN_FAILED, WatchPairError.REJECTED -> R.string.ui_settings_watch_failed_sign_in
    WatchPairError.PUSH_UNAVAILABLE -> R.string.ui_settings_watch_failed_push
    WatchPairError.NETWORK, null -> R.string.ui_settings_watch_failed_network
}
