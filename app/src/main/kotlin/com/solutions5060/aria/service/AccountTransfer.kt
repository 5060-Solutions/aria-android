package com.solutions5060.aria.service

import android.app.backup.BackupManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.solutions5060.aria.AppLanguage
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.fixtures.Fixtures
import com.solutions5060.aria.provisioning.DEFAULT_API_URL
import com.solutions5060.aria.security.SecurePrefs
import com.solutions5060.aria.watch.PrefsWatchAutoSetupSetting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal enum class TransferStatus { OFF, REMOVING, WAITING, CLOUD, NEARBY, PARTIAL, UNAVAILABLE }

/** Only Play-signed Aria can use the cloud's Android RP. Never send self-hosted lines to it. */
internal object AccountTransfer {
    private const val SIGNING_CERTIFICATE = "iJiRTUumyvVtDFCUEqAPgF5tmPbJheKd5uoAyE9mmJc"
    private const val LOCAL = "aria_restore_local"
    private const val MIN_PLAY_SERVICES = 242_200_000
    private const val RETRY = "backgroundRestore"
    private val state = MutableStateFlow(TransferStatus.WAITING)
    val status = state.asStateFlow()
    private val serial = Mutex()
    private val scheduled = AtomicBoolean(false)
    @Volatile private var epoch = 0L
    @Volatile private var discoveredAt = -1L
    @Volatile private var playSigned: Boolean? = null
    private var preferencesChanged: SharedPreferences.OnSharedPreferenceChangeListener? = null

    // APK signing identity is stable for this process. Play services may still
    // be updating during Android setup and must be checked on each attempt.
    private fun trustedInstall(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 28 || Fixtures.active) return false
        return playSigned ?: runCatching {
            context.packageManager.hasSigningCertificate(
                context.packageName, Base64.getUrlDecoder().decode(SIGNING_CERTIFICATE), PackageManager.CERT_INPUT_SHA256,
            ).also { playSigned = it }
        }.getOrDefault(false)
    }

    private fun playStatus(context: Context): Int = runCatching {
        GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context, MIN_PLAY_SERVICES)
    }.getOrDefault(ConnectionResult.SERVICE_MISSING)

    private fun available(context: Context): Boolean = trustedInstall(context) && playStatus(context) == ConnectionResult.SUCCESS

    /** Keep manual setup immediate on unsupported phones without a previous backup. */
    fun shouldCheck(context: Context): Boolean = canRestore(context) &&
        (RestoreServices.canStart(playStatus(context)) || TransferPreferences.file(context).isFile)

    internal fun local(context: Context): SharedPreferences =
        context.getSharedPreferences(LOCAL, Context.MODE_PRIVATE)
    private fun prefs(context: Context) = context.getSharedPreferences(EngineManager.PREFS_NAME, Context.MODE_PRIVATE)
    private fun pendingClear(context: Context) = File(context.noBackupFilesDir, "clear-android-restore")

    /** Serialize the final write with a deliberate choice of QR or manual setup.
     * The network, Play services and the PBX never run under this monitor. */
    fun cancelAttempt(context: Context) = synchronized(AccountSetup) {
        synchronized(this) { epoch++ }
        local(context).edit { remove(RETRY).putBoolean("manual", true) }
    }

    fun allowOneNetworkRetry(context: Context): Boolean = synchronized(AccountSetup) {
        canRestore(context) && previousSetup(context) &&
            local(context).commitTransfer { putBoolean(RETRY, true) }
    }

    fun awaitingNetwork(context: Context) = local(context).getBoolean(RETRY, false) && canRestore(context)

    fun showInSettings(context: Context) =
        available(context) && cloudAccount(prefs(context).getString("api_url", null).orEmpty())

    fun enabled(context: Context) = !local(context).getBoolean("disabled", false)

    fun canRestore(context: Context): Boolean = trustedInstall(context) && enabled(context) &&
        !local(context).getBoolean("signedOut", false) && !local(context).getBoolean("manual", false) &&
        !needsClear(context) && !AccountSetup.provisioned(context)

    // Google can transfer just the key. Once it has been found locally,
    // a network outage should offer the same recovery as an app-data restore.
    // The marker alone never authenticates a user. A fresh install has neither.
    private fun previousSetup(context: Context) =
        discoveredAt == epoch || TransferPreferences.read(context) != null

    suspend fun hasPreviousSetup(context: Context) = withContext(Dispatchers.IO) {
        canRestore(context) && previousSetup(context)
    }

    /** Successful background restore persists the language choice for the first real activity. */
    fun accepted(context: Context, language: String?) {
        local(context).edit(commit = true) { clear().putString("applyLanguage", language) }
        TransferPreferences.file(context).delete()
    }

    fun applyLanguage(context: Context) {
        val language = local(context).getString("applyLanguage", null) ?: return
        local(context).edit { remove("applyLanguage") }
        if (language in AppLanguage.TAGS && language != AppLanguage.current()) AppLanguage.set(language)
    }

    suspend fun restore(context: Context, retry: Boolean = false): RestoreOutcome = withContext(Dispatchers.IO) {
        if (!canRestore(context)) return@withContext RestoreOutcome.NOT_RESTORED
        val first = epoch
        // Do not hold the enrollment lock while Android updates Play services.
        if (!RestoreServices.awaitReady({ first == epoch }) { playStatus(context) }) {
            return@withContext RestoreOutcome.NOT_RESTORED
        }
        try {
            serial.withLock {
                if (first != epoch || !canRestore(context)) return@withLock RestoreOutcome.NOT_RESTORED
                if (retry && !awaitingNetwork(context)) return@withLock RestoreOutcome.NOT_RESTORED
                val marker = TransferPreferences.read(context)
                val accounts = try {
                    protocol(context).retrieve(marker?.keyId) { discoveredAt = first }
                } catch (_: UnknownRestoreKey) {
                    currentCoroutineContext().ensureActive()
                    synchronized(AccountSetup) {
                        if (first == epoch && canRestore(context) && (!retry || awaitingNetwork(context))) {
                            // Same durable clear as sign-out. Never loop on a revoked key
                            // or discard a key enrolled during manual setup.
                            signOut(context)
                        }
                    }
                    return@withLock RestoreOutcome.NOT_RESTORED
                }
                currentCoroutineContext().ensureActive()
                synchronized(AccountSetup) {
                    if (first != epoch || (retry && !awaitingNetwork(context))) RestoreOutcome.NOT_RESTORED
                    else AccountSetup.restore(context, accounts, marker)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No Google key, offline, revoked or unavailable. Never replace normal setup.
            RestoreOutcome.NOT_RESTORED
        }
    }

    private fun protocol(context: Context) = RestoreProtocol(PlayRestoreKeys(context), CloudRestoreServer)

    private class Source(
        val primary: String,
        val owner: String,
        val jwt: String,
        val proofs: List<RestoreProof>,
        val partial: Boolean,
        val protection: TransferProtection,
    ) {
        val stamp = proofs.joinToString(",") { it.deviceId } + ":${protection.appLock}:${protection.encryption}"
    }

    private fun source(context: Context): Source? {
        val prefs = prefs(context)
        if (!cloudAccount(prefs.getString("api_url", null).orEmpty())) return null
        val primary = lineUUID(prefs.getString("device_id", null)) ?: return null
        val owner = lineUUID(prefs.getString("extension_id", null)) ?: return null
        val password = SecurePrefs.getString(context, "sip_password")?.takeIf { it.isNotEmpty() } ?: return null
        val jwt = SecurePrefs.getString(context, "jwt")?.takeIf { it.isNotEmpty() } ?: return null
        val lines = PhoneLines.forTransfer(owner) ?: return null
        val eligible = lines.filter { cloudAccount(it.config.apiUrl) && !it.restoring && lineUUID(it.deviceId) != null }
        val proofs = listOf(RestoreProof(primary, password)) +
            eligible.take(MAX_RESTORE_LINES - 1).map { RestoreProof(it.deviceId, it.config.password) }
        val protection = TransferProtection(
            prefs.getBoolean("app_lock_enabled", false), prefs.getBoolean("require_encryption", false),
        )
        return Source(primary, owner, jwt, proofs, proofs.size != lines.size + 1, protection)
    }

    fun onLaunch(context: Context) {
        if (!trustedInstall(context)) return
        // From now on the activity owns setup, even when it opens from a provisioning link.
        synchronized(AccountSetup) { local(context).edit { remove(RETRY) } }
        applyLanguage(context)
        val app = context.applicationContext
        if (preferencesChanged == null) {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key in setOf("app_lock_enabled", "require_encryption", "video_calls", "codec_order",
                        "app_lock_timeout_secs", "theme_mode", "dynamic_color", "show_caller_verification", "light", "strong",
                        PrefsWatchAutoSetupSetting.KEY)) changed(app)
            }
            preferencesChanged = listener
            listOf(EngineManager.PREFS_NAME, "aria_ui_prefs", "voice_quality", PrefsWatchAutoSetupSetting.FILE).forEach {
                app.getSharedPreferences(it, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(listener)
            }
        }
        val local = local(context)
        state.value = when {
            !enabled(context) -> disabledStatus(context)
            local.contains("credential") -> storedStatus(local)
            else -> TransferStatus.WAITING
        }
        if (needsClear(context) || AccountSetup.provisioned(context)) changed(context)
    }

    @Synchronized
    fun signedIn(context: Context) {
        epoch++
        local(context).edit { remove("signedOut").remove("manual").remove(RETRY) }
        TransferPreferences.file(context).delete()
        changed(context)
    }

    /** Coalesce sign-in, FCM rotation and line updates. Calling threads never wait for Google. */
    fun changed(context: Context) {
        val app = context.applicationContext
        if (!scheduled.compareAndSet(false, true)) return
        AppScope.scope.launch {
            delay(600)
            scheduled.set(false)
            val first = epoch
            if (!trustedInstall(app) || !RestoreServices.awaitReady({ first == epoch }) { playStatus(app) }) return@launch
            try {
                serial.withLock { synchronize(app) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (enabled(app) && !local(app).contains("credential")) state.value = TransferStatus.UNAVAILABLE
            }
        }
    }

    private fun storedStatus(local: SharedPreferences) = when {
        local.getBoolean("partial", false) -> TransferStatus.PARTIAL
        local.getBoolean("cloud", false) -> TransferStatus.CLOUD
        else -> TransferStatus.NEARBY
    }

    private fun needsClear(context: Context) = pendingClear(context).exists() ||
        local(context).getBoolean("clear", false)

    private fun disabledStatus(context: Context) =
        if (needsClear(context) || local(context).contains("revoke")) TransferStatus.REMOVING else TransferStatus.OFF

    private suspend fun synchronize(context: Context) {
        val first = epoch
        val cleared = clearIfPending(context)
        if (local(context).getBoolean("signedOut", false)) return
        if (!enabled(context)) {
            revokeIfPending(context)
            if (!enabled(context)) state.value = disabledStatus(context)
            return
        }
        if (!cleared) {
            state.value = TransferStatus.UNAVAILABLE
            return
        }
        val account = source(context) ?: return
        val local = local(context)
        val now = System.currentTimeMillis()
        val since = now - local.getLong("saved", 0L)
        val renewAfter = TimeUnit.DAYS.toMillis(if (local.getBoolean("cloud", false)) 60 else 7)
        val fresh = local.contains("credential") && account.stamp == local.getString("stamp", null) &&
            since in 0 until renewAfter
        val registration = if (fresh) null else {
            if (EngineManager.knownPushToken(context).isBlank()) return
            val gateway = protocol(context)
            var replacing = false
            suspend fun enroll(jwt: String) = gateway.enroll(jwt, account.proofs, account.protection) {
                synchronized(this) {
                    check(first == epoch && enabled(context))
                    // Creation replaces the local key. If the server never confirms
                    // the replacement, never advertise or back up the previous ID.
                    replacing = true
                    state.value = TransferStatus.WAITING
                    check(local.commitTransfer { remove("credential").remove("snapshot").remove("written") })
                }
            }
            try {
                enroll(account.jwt)
            } catch (e: RestoreRefused) {
                if (replacing || e.status != 401 || first != epoch) throw e
                // An upgrade may find an old session. Reauthenticate only against this line's own PBX.
                val sip = EngineManager.savedCredentials(context) ?: throw e
                val login = PbxApiClient(DEFAULT_API_URL).extensionLogin(sip.username, sip.password, sip.domain)
                if (login.extensionId != account.owner || first != epoch) throw e
                enroll(login.jwt)
            }
        }
        if (first != epoch || !enabled(context) || source(context)?.stamp != account.stamp) return
        val outbound = PhoneLines.accounts.value.outboundId
        val language = local.getString("applyLanguage", null) ?: AppLanguage.current()
        val editor = local.edit().putString("outbound", outbound).putString("language", language)
            .putBoolean("partial", account.partial)
        if (registration != null) {
            editor.putString("stamp", account.stamp).putLong("saved", now)
                .putString("credential", registration.id).putBoolean("cloud", registration.cloud)
                .putBoolean("canWrite", registration.preferencesSupported)
        }
        synchronized(this) {
            if (first != epoch) return
            check(editor.commit())
            state.value = storedStatus(local)
        }
        updatePreferences(context, local, first)
    }

    private suspend fun updatePreferences(context: Context, local: SharedPreferences, first: Long) {
        val marker = synchronized(this) {
            if (first != epoch) return
            val current = TransferPreferences.capture(context, local) ?: return
            if (current.encode() != local.getString("snapshot", null)) {
                check(local.commitTransfer { putLong("revision", current.revision + 1) })
                val next = TransferPreferences.capture(context, local) ?: return
                check(local.commitTransfer { putString("snapshot", next.encode()) })
                BackupManager(context).dataChanged()
                next
            } else current
        }
        // The OS file remains the fallback on devices without largeBlob.
        if (!local.getBoolean("canWrite", false) || local.getLong("written", -1) == marker.revision) return
        if (withTimeoutOrNull(5_000) { protocol(context).savePreferences(marker) } == true) {
            synchronized(this) {
                if (first == epoch) local.edit { putLong("written", marker.revision) }
            }
        }
    }

    /** A user turning off transfer stays signed in. Retry server revocation after a network loss. */
    private suspend fun revokeIfPending(context: Context) {
        val local = local(context)
        val id = local.getString("revoke", null) ?: return
        if (enabled(context) || !showInSettings(context) || id != prefs(context).getString("device_id", null)) return
        val jwt = SecurePrefs.getString(context, "jwt") ?: return
        val gateway = protocol(context)
        try {
            gateway.revoke(id, jwt)
        } catch (e: RestoreRefused) {
            if (e.status == 401) {
                val sip = EngineManager.savedCredentials(context) ?: return
                val login = PbxApiClient(DEFAULT_API_URL).extensionLogin(sip.username, sip.password, sip.domain)
                if (login.extensionId != prefs(context).getString("extension_id", null) || enabled(context)) return
                gateway.revoke(id, login.jwt)
            } else if (e.status != 404) throw e
        }
        if (local.getString("revoke", null) == id) local.edit { remove("revoke") }
    }

    private suspend fun clearIfPending(context: Context): Boolean {
        val file = pendingClear(context)
        if (!needsClear(context)) return true
        if (!available(context)) return false
        val cleared = withTimeoutOrNull(6_000) { PlayRestoreKeys(context).clear() } == true
        if (!cleared || (file.exists() && !file.delete())) return false
        return local(context).commitTransfer { remove("clear") }
    }

    fun setEnabled(context: Context, value: Boolean) {
        if (!value) {
            forget(context, signedOut = false)
            return
        }
        local(context).edit { remove("disabled").remove("revoke") }
        state.value = TransferStatus.WAITING
        changed(context)
    }

    fun signOut(context: Context) = forget(context, signedOut = true)

    @Synchronized
    private fun forget(context: Context, signedOut: Boolean) {
        epoch++
        val app = context.applicationContext
        val local = local(app)
        val disable = !signedOut || !enabled(app)
        // Remember to remove an old key even if Play services is temporarily unavailable.
        val active = trustedInstall(app)
        val account = prefs(app)
        val device = lineUUID(account.getString("device_id", null))
        val token = if (active && cloudAccount(account.getString("api_url", null).orEmpty())) {
            SecurePrefs.getString(app, "jwt")
        } else null
        if (active) try {
            pendingClear(app).createNewFile()
        } catch (_: java.io.IOException) {
            // The local flag below survives if the marker could not be created.
        }
        local.edit(commit = true) {
            clear()
            putBoolean("disabled", disable)
            putBoolean("signedOut", signedOut)
            putBoolean("clear", active)
            putString("revoke", device.takeIf { !signedOut && token != null })
        }
        state.value = if (disable) disabledStatus(app) else TransferStatus.WAITING
        TransferPreferences.file(app).delete()
        if (!active) return
        BackupManager(app).dataChanged()
        AppScope.scope.launch {
            serial.withLock {
                // Clear the Google key even without network. Retry a failed server
                // removal on reconnect or through the encrypted device removal queue.
                try {
                    clearIfPending(app)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A failed local clear stays pending.
                }
                try {
                    if (!signedOut) revokeIfPending(app)
                    else if (device != null && token != null) protocol(app).revoke(device, token)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The pending removal survives the failure.
                }
                if (!enabled(app)) state.value = disabledStatus(app)
            }
        }
    }
}
