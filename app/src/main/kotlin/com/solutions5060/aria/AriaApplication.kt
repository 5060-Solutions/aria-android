package com.solutions5060.aria

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.util.Log
import com.solutions5060.aria.service.DiagLog
import android.content.Context
import com.solutions5060.aria.security.SecurePrefs
import com.solutions5060.aria.provisioning.SetupLinkFlow
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.call.TelecomAccount
import com.solutions5060.aria.service.GatewayConnection
import com.solutions5060.aria.service.EngineManager
import com.solutions5060.aria.pbx.SelfServiceState
import com.solutions5060.aria.voicemail.VoicemailMonitor
import com.solutions5060.aria.messaging.MessagingNotifier
import com.solutions5060.aria.service.NetworkMonitor
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.launch
import uniffi.aria_mobile.initRuntime
import uniffi.aria_mobile.shutdownRuntime

class AriaApplication : Application(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder()
            .setJobSchedulerJobIdRange(0, com.solutions5060.aria.service.RestoreRegistrationJob.JOB_ID - 1)
            .build()


    companion object {
        /**
         * Rings for incoming calls. A self-managed call plays its own
         * ringtone, and a channel's sound cannot change after creation, so this
         * replaces the old silent "incoming_call" channel rather than editing it.
         */
        const val CHANNEL_INCOMING_CALL = "incoming_call_ring"
        private const val LEGACY_CHANNEL_INCOMING_CALL = "incoming_call"
        const val CHANNEL_ACTIVE_CALL = "active_call"
        private const val TAG = "AriaApp"
    }

    private var networkMonitor: NetworkMonitor? = null

    override fun onCreate() {
        super.onCreate()
        val account = getSharedPreferences("aria_prefs", Context.MODE_PRIVATE)
        SetupLinkFlow.repairedApi(
            account.getString("api_url", null),
            account.getString("tenant_domain", null),
            account.getString("sip_username", null),
        )?.let { account.edit().putString("api_url", it).apply() }
        com.solutions5060.aria.pbx.DialCountry.init(this)
        Txt.install(this)
        // The directory's copy on the device, read off the main thread before a call needs a name from it.
        AppScope.scope.launch { com.solutions5060.aria.directory.CompanyDirectory.repository(this@AriaApplication) }

        // Migrate any legacy plaintext secrets into encrypted storage before
        // anything reads credentials.
        SecurePrefs.migrateFrom(this, account)

        if (BuildConfig.DEBUG) {
            DiagLog.logcat = true
            val file = java.io.File(filesDir, "diag.log")
            DiagLog.fileSink = { line ->
                // Rotate while running: at 512 KB the file becomes diag.log.1.
                if (file.length() > DiagLog.MAX_FILE_BYTES) {
                    file.renameTo(java.io.File(filesDir, "diag.log.1"))
                }
                file.appendText(line + "\n")
            }
        }

        // A background retry of removing a watch from the PBX may find its JWT expired: sign in again, but only as its owner.
        com.solutions5060.aria.pbx.RemovalReauth.provider = com.solutions5060.aria.watch.WatchPairing.removalReauth(this)

        // Initialize the Rust runtime (via UniFFI)
        initRuntime()

        // Create notification channels
        createNotificationChannels()

        // Register phone account for Telecom integration
        TelecomAccount.register(this)
        CallManager.init(this)
        com.solutions5060.aria.service.PhoneLines.restore(this)
        // Recordings from before encryption at rest, or left plain while the key was out of reach.
        CallManager.sweepRecordings()

        // Start network monitoring for registration resilience.
        // Uses SipEngineHolder.engine which is set when the user provisions.
        networkMonitor = NetworkMonitor(this)
        networkMonitor?.start()
        Log.i(TAG, "Network monitor started")
        // Reports which network this phone is on, and when it leaves one during another device's call.
        com.solutions5060.aria.proximity.ProximityMonitor.start(this)
        // Tells the PBX whether the paired watch is connected (nothing without a paired watch).
        com.solutions5060.aria.watch.WatchPairing.syncConnection(this)
        // Store updates and the minimum version (release builds only).
        com.solutions5060.aria.updates.StoreUpdates.init(this)
        // The app language and the live call, for the watch (nothing reaches a phone without one).
        com.solutions5060.aria.watch.WatchHandoff.start(this)

        // Back in the foreground: build the engine if there is none (started
        // offline, or a push-only process), or confirm the registration.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                com.solutions5060.aria.security.AppLock.get(this@AriaApplication).onForeground()
                if (com.solutions5060.aria.fixtures.Fixtures.active) return
                GatewayConnection.onForeground(this@AriaApplication)
                // At most once a day: app-versions.json and Google Play.
                com.solutions5060.aria.updates.StoreUpdates.onForeground()
                // DND / forwarding may have been changed from another device or the portal.
                if (EngineManager.savedCredentials(this@AriaApplication) != null) {
                    SelfServiceState.refresh(this@AriaApplication)
                    // Checks now, then every minute until the app goes to the background.
                    VoicemailMonitor.startPolling(this@AriaApplication)
                    // Calls on the user's other devices, and Bluetooth proximity if switched on.
                    com.solutions5060.aria.move.CallMoveDriver.start(this@AriaApplication)
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                com.solutions5060.aria.security.AppLock.get(this@AriaApplication).onBackground()
                VoicemailMonitor.stopPolling()
                com.solutions5060.aria.move.CallMoveDriver.stop(this@AriaApplication)
            }
        })
    }

    override fun onTerminate() {
        networkMonitor?.stop()
        shutdownRuntime()
        super.onTerminate()
    }

    /** A language change (system or in-app) renames the channels; the same id updates in place. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        createNotificationChannels()
        // The watch follows the language the app shows, which follows the system's by default.
        com.solutions5060.aria.watch.WatchHandoff.publishSettings(this)
    }

    fun createNotificationChannels() {
        val text = AppLanguage.localized(this)
        val manager = getSystemService(NotificationManager::class.java)

        val incomingChannel = NotificationChannel(
            CHANNEL_INCOMING_CALL,
            text.getString(R.string.channel_incoming_calls),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = text.getString(R.string.channel_incoming_calls_desc)
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 1000, 500, 1000)
        }

        val activeChannel = NotificationChannel(
            CHANNEL_ACTIVE_CALL,
            text.getString(R.string.channel_active_calls),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = text.getString(R.string.channel_active_calls_desc)
        }

        val voicemailChannel = NotificationChannel(
            VoicemailMonitor.CHANNEL,
            text.getString(R.string.voicemail_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        )

        val messagesChannel = NotificationChannel(
            MessagingNotifier.CHANNEL,
            text.getString(R.string.messages_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = text.getString(R.string.messages_channel_desc)
        }

        com.solutions5060.aria.proximity.HandoffNotifier.createChannel(this)
        com.solutions5060.aria.hold.HoldWaitNotifier.createChannel(this)
        com.solutions5060.aria.watch.AndroidWatchSetupNotifier.createChannel(this)
        manager.createNotificationChannel(voicemailChannel)
        manager.createNotificationChannel(messagesChannel)
        manager.deleteNotificationChannel(LEGACY_CHANNEL_INCOMING_CALL)
        manager.createNotificationChannel(incomingChannel)
        manager.createNotificationChannel(activeChannel)
    }
}
