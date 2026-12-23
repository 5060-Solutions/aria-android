package com.solutions5060.aria.watch

import android.app.KeyguardManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.move.CallMoveCoordinator
import com.solutions5060.aria.pbx.AccountId
import com.solutions5060.aria.pbx.DeviceRemovals
import com.solutions5060.aria.pbx.PendingRemoval
import com.solutions5060.aria.pbx.RemovalReauth
import com.solutions5060.aria.pbx.StoredPbxAuth
import com.solutions5060.aria.pbx.of
import com.solutions5060.aria.security.AppLock
import com.solutions5060.aria.security.SecurePrefs
import com.solutions5060.aria.service.DiagLog
import com.solutions5060.aria.service.EngineManager
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.launch

/**
 * The watch pairing state on the phone, in its own prefs file: unpairing
 * clears the device but keeps [generation], and signing out does not touch it.
 */
class PrefsWatchPairingStore(
    private val prefs: SharedPreferences,
    private val log: (String) -> Unit = { DiagLog.log("watch", it) },
) : WatchPairingStore {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE),
    )

    override var generation: Long
        get() = prefs.getLong(KEY_GENERATION, 0L)
        set(value) = prefs.edit { putLong(KEY_GENERATION, value) }

    override var deviceId: String?
        get() = prefs.getString(KEY_DEVICE_ID, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_DEVICE_ID) else putString(KEY_DEVICE_ID, value) }

    override var paired: Boolean
        get() = prefs.getBoolean(KEY_PAIRED, false)
        set(value) = prefs.edit { putBoolean(KEY_PAIRED, value) }

    override var watchName: String?
        get() = prefs.getString(KEY_WATCH_NAME, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_WATCH_NAME) else putString(KEY_WATCH_NAME, value) }

    override var nodeId: String?
        get() = prefs.getString(KEY_NODE_ID, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_NODE_ID) else putString(KEY_NODE_ID, value) }

    private var notSavedLogged = false

    override var lastSeq: Long
        get() = prefs.getLong(KEY_LAST_SEQ, 0L)
        // commit(), not apply(): the seq must be on disk before the report is sent, or a kill
        // in between could let a later process reuse it. Callers keep this off the Main thread.
        set(value) {
            val saved = prefs.edit().putLong(KEY_LAST_SEQ, value).commit()
            if (saved) {
                notSavedLogged = false
            } else if (!notSavedLogged) {
                // One line per streak; a good write re-arms it.
                notSavedLogged = true
                log("watch link seq not saved")
            }
        }

    private companion object {
        const val FILE = "aria_watch_pairing"
        const val KEY_GENERATION = "generation"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_PAIRED = "paired"
        const val KEY_WATCH_NAME = "watch_name"
        const val KEY_NODE_ID = "node_id"
        const val KEY_LAST_SEQ = "last_watch_connected_seq"
    }
}

object WatchPairing {
    @Volatile
    private var instance: WatchPairingController? = null

    /** Check both locks even when a setup request arrives through the background service. */
    internal fun unlocked(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false &&
            AppLock.get(context).mayShareAccount()

    /** The process-wide controller. */
    fun controller(context: Context): WatchPairingController {
        val appContext = context.applicationContext
        return instance ?: synchronized(this) {
            instance ?: WatchPairingController(
                link = GmsWatchLink(appContext),
                store = PrefsWatchPairingStore(appContext),
                account = { generation -> accountPayload(appContext, generation) },
                mayShareAccount = { unlocked(appContext) && currentAccountId(appContext) != null },
                unregisterOnPbx = { deviceId ->
                    // Never blocks on the answer: a removal the PBX could not take stays pending and is retried in the background.
                    try {
                        val auth = StoredPbxAuth(appContext)
                        val jwt = auth.savedJwt() ?: auth.relogin()
                        DeviceRemovals.of(appContext).request(
                            PendingRemoval(auth.apiUrl(), deviceId, jwt, currentAccountId(appContext)),
                            signInAgain = { auth.relogin() },
                        )
                    } catch (e: Exception) {
                        DiagLog.log("watch", "Watch removal not requested: ${e.javaClass.simpleName}")
                    }
                },
                announceUnpaired = { deviceId -> connectedSync(appContext).onUnpaired(deviceId) },
                clock = System::currentTimeMillis,
            ).also { instance = it }
        }
    }

    /**
     * Pairs the watch with [nodeId] (the nearest watch when null) and, once paired,
     * tells the PBX it is connected. Returns how the pairing ended.
     */
    suspend fun pairAndReport(context: Context, nodeId: String?): WatchPairingStatus {
        val appContext = context.applicationContext
        val controller = controller(appContext)
        val ran = controller.pair(nodeId)
        val result = controller.status.value
        // A preflight error preserves the old pairing in Settings but must not
        // acknowledge a new one or announce a disconnected watch as reachable.
        if (result is WatchPairingStatus.Paired && result.setupError != null) {
            return WatchPairingStatus.Failed(result.setupError)
        }
        // Joined another tap's pairing: that one reports, and it may have been for another watch.
        if (!ran) {
            val sameWatch = nodeId == null || controller.pairedNodeId == nodeId
            return if (result is WatchPairingStatus.Paired && !sameWatch) WatchPairingStatus.Failed(WatchPairError.NETWORK) else result
        }
        if (result is WatchPairingStatus.Paired) {
            // A setup offer still posted is moot now, whichever way the watch was paired.
            AndroidWatchSetupNotifier(appContext).cancel()
            // Paired just now: the watch is connected, so tell the PBX.
            connectedSync(appContext).onLink(true)
        }
        return result
    }

    /**
     * The user removed the watch in Settings: do not offer that watch again on the
     * home screen, nor set it up automatically right back.
     */
    suspend fun unpairByUser(context: Context) {
        val appContext = context.applicationContext
        val controller = controller(appContext)
        controller.pairedNodeId?.let { setupOffer(appContext).notNow(it) }
        controller.unpair()
    }

    @Volatile
    private var offerInstance: WatchSetupOffer? = null

    /** The home card's state and buttons. */
    fun setupOffer(context: Context): WatchSetupOffer {
        val appContext = context.applicationContext
        return offerInstance ?: synchronized(this) {
            offerInstance ?: WatchSetupOffer(
                watches = WatchPresence.watches,
                status = controller(appContext).status,
                dismissals = PrefsWatchSetupDismissals(appContext),
                pair = { nodeId -> pairAndReport(appContext, nodeId) },
                connected = WatchPresence.connected,
            ).also { offerInstance = it }
        }
    }

    @Volatile
    private var autoSetupSettingInstance: PrefsWatchAutoSetupSetting? = null

    /** A Data Layer event may have created the setting before phone restore finished. */
    @Synchronized
    internal fun reloadAutoSetupSetting() {
        autoSetupSettingInstance?.reload()
    }

    /** "Set up watches automatically" in Settings. */
    fun autoSetupSetting(context: Context): WatchAutoSetupSetting {
        val appContext = context.applicationContext
        return autoSetupSettingInstance ?: synchronized(this) {
            autoSetupSettingInstance ?: PrefsWatchAutoSetupSetting(appContext).also { autoSetupSettingInstance = it }
        }
    }

    @Volatile
    private var autoSetupInstance: WatchAutoSetup? = null

    /** Sets up a connected watch with Aria without a tap, when the setting is on. */
    fun autoSetup(context: Context): WatchAutoSetup {
        val appContext = context.applicationContext
        return autoSetupInstance ?: synchronized(this) {
            autoSetupInstance ?: WatchAutoSetup(
                setting = autoSetupSetting(appContext),
                signedIn = { currentAccountId(appContext) != null },
                // Pairing hands the account to the watch: never from a locked phone. A watch
                // found while locked is set up the next time Aria is open.
                unlocked = { unlocked(appContext) },
                dismissed = { setupOffer(appContext).turnedDown.value },
                status = { controller(appContext).status.value },
                pair = { nodeId -> pairAndReport(appContext, nodeId) },
                notifyPaired = { watch -> AndroidWatchSetupNotifier(appContext).paired(watch) },
            ).also { autoSetupInstance = it }
        }
    }

    /** A watch's setup request and the notification's action. */
    fun setupRequests(context: Context): WatchSetupRequests {
        val appContext = context.applicationContext
        return WatchSetupRequests(
            link = GmsWatchLink(appContext),
            signedIn = { currentAccountId(appContext) != null },
            canNotify = { unlocked(appContext) && AndroidWatchSetupNotifier.canNotify(appContext) },
            notifier = AndroidWatchSetupNotifier(appContext),
            pair = { nodeId -> pairAndReport(appContext, nodeId) },
            pairing = { controller(appContext).status.value == WatchPairingStatus.Pairing },
        )
    }

    @Volatile
    private var syncInstance: WatchConnectedSync? = null

    /** Tells the PBX whether the watch is connected; see [WatchConnectedSync]. */
    fun connectedSync(context: Context): WatchConnectedSync {
        val appContext = context.applicationContext
        return syncInstance ?: synchronized(this) {
            syncInstance ?: WatchConnectedSync(
                store = PrefsWatchPairingStore(appContext),
                scope = AppScope.scope,
                clock = System::currentTimeMillis,
                post = { _, body ->
                    val auth = StoredPbxAuth(appContext)
                    val urn = CallMoveCoordinator.sipInstance(appContext)
                    WatchConnectedReporter.send(auth, PbxApiClient(auth.apiUrl()), urn, body)
                },
                log = { DiagLog.log("watch", it) },
                reachable = {
                    try {
                        pairedWatchReachableNow(appContext)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                },
            ).also { syncInstance = it }
        }
    }

    /** App start: reads whether the watch is reachable now and reports it (only if paired). */
    fun syncConnection(context: Context) {
        val appContext = context.applicationContext
        if (!PrefsWatchPairingStore(appContext).paired) return
        AppScope.scope.launch {
            val connected = try {
                pairedWatchReachableNow(appContext)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            connectedSync(appContext).onLink(connected)
        }
    }

    /** Whether the paired watch (not just any watch with Aria) is reachable now. */
    private suspend fun pairedWatchReachableNow(appContext: Context): Boolean =
        pairedWatchReachable(
            PrefsWatchPairingStore(appContext).nodeId,
            GmsWatchLink(appContext).reachableNodes().map { it.id },
        )

    /**
     * Sign-out: captures the JWT and API URL now (the account is cleared right
     * after), then unpairs in the background with those values.
     */
    fun signOut(context: Context) {
        val appContext = context.applicationContext
        val controller = controller(appContext)
        val jwt = SecurePrefs.getString(appContext, "jwt", null)?.ifEmpty { null }
        val apiUrl = appContext.getSharedPreferences(EngineManager.PREFS_NAME, Context.MODE_PRIVATE)
            .getString("api_url", "")?.ifEmpty { null }
        val urn = runCatching { CallMoveCoordinator.sipInstance(appContext) }.getOrNull()
        val accountId = currentAccountId(appContext)
        // A setup offer cannot be answered once signed out.
        AndroidWatchSetupNotifier(appContext).cancel()
        AppScope.scope.launch {
            controller.unpair(
                announce = { deviceId ->
                    if (jwt != null && apiUrl != null && urn != null) {
                        connectedSync(appContext).onUnpaired(deviceId) { _, body ->
                            PbxApiClient(apiUrl).reportProximity(jwt, urn, body)
                            null
                        }
                    } else {
                        connectedSync(appContext).onUnpaired(deviceId) { _, _ -> null }
                    }
                },
                unregister = { deviceId ->
                    // The account is gone by now, so there is no re-login: a refused JWT ends the removal.
                    if (jwt != null && apiUrl != null) {
                        DeviceRemovals.of(appContext).request(PendingRemoval(apiUrl, deviceId, jwt, accountId))
                    }
                },
            )
        }
    }

    /** Who is signed in on this phone, as an [AccountId], or null when nobody is. */
    fun currentAccountId(context: Context): String? {
        val prefs = context.getSharedPreferences(EngineManager.PREFS_NAME, Context.MODE_PRIVATE)
        val apiUrl = prefs.getString("api_url", "")?.ifEmpty { null } ?: return null
        val credentials = EngineManager.savedCredentials(context) ?: return null
        if (credentials.password.isEmpty()) return null
        return AccountId.of(apiUrl, prefs.getString("tenant_domain", "") ?: "", credentials.username)
    }

    /** The retry sign-in for the phone: only as the account that owns the removal. */
    fun removalReauth(context: Context): (PendingRemoval) -> String? {
        val appContext = context.applicationContext
        return RemovalReauth.forAccount({ currentAccountId(appContext) }) { StoredPbxAuth(appContext).relogin() }
    }

    private fun accountPayload(context: Context, generation: Long): WatchAccountPayload? {
        val credentials = EngineManager.savedCredentials(context) ?: return null
        if (credentials.password.isEmpty()) return null
        val prefs = context.getSharedPreferences(EngineManager.PREFS_NAME, Context.MODE_PRIVATE)
        val apiUrl = prefs.getString("api_url", "")?.ifEmpty { null } ?: return null
        return WatchAccountPayload(
            version = WatchAccountPayload.VERSION,
            generation = generation,
            apiUrl = apiUrl,
            tenantDomain = prefs.getString("tenant_domain", "") ?: "",
            extension = credentials.username,
            sipPassword = credentials.password,
            sipDomain = credentials.domain,
            sipRegistrar = credentials.registrar,
            sipTransport = credentials.transport,
            sipPort = credentials.port.toInt(),
            displayName = credentials.displayName,
            gatewayUrl = prefs.getString("gateway_url", null)?.ifEmpty { null },
            voicemailAccess = prefs.getString("voicemail_access", null)?.ifEmpty { null },
        )
    }
}
