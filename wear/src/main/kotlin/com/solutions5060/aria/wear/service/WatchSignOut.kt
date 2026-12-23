package com.solutions5060.aria.wear.service

import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.solutions5060.aria.pbx.AccountId
import com.solutions5060.aria.pbx.DeviceRemovals
import com.solutions5060.aria.pbx.PendingRemoval
import com.solutions5060.aria.pbx.RemovalReauth
import com.solutions5060.aria.pbx.of
import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.watch.WatchAccountPayload
import com.solutions5060.aria.watch.WatchPairingState
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.wear.WatchScope
import com.solutions5060.aria.wear.account.WatchAccountChanges
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchPbxAuth
import com.solutions5060.aria.wear.glance.GlanceUpdates
import com.solutions5060.aria.wear.status.WatchStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

object WatchSignOut {
    private const val TAG = "WatchSignOut"
    private const val GATEWAY_TIMEOUT_MILLIS = 5_000L

    /**
     * Unregisters this watch from the PBX and the gateway, tells the phone, then wipes. Every step is best
     * effort, and once started it runs to the end even if the caller is canceled (the screen that asked
     * went away during the gateway wait): the credentials never stay behind.
     */
    suspend fun signOut(context: Context) = withContext(NonCancellable) {
        WatchAccountChanges.serialized { signOutLocked(context.applicationContext) }
    }

    private suspend fun signOutLocked(appContext: Context) {
        val store = WatchAccountStore(appContext)
        signOutSteps(
            unregister = {
                val account = store.account()
                val deviceId = store.pbxDeviceId
                if (account != null && deviceId != null) {
                    try {
                        // One try now; a removal the PBX could not take is kept (encrypted) and retried in the background.
                        val client = PbxApiClient(account.apiUrl)
                        val auth = WatchPbxAuth(store, { client }) { }
                        val jwt = auth.savedJwt() ?: auth.relogin()
                        DeviceRemovals.of(appContext).request(
                            PendingRemoval(account.apiUrl, deviceId, jwt, accountId(account)),
                            signInAgain = { auth.relogin() },
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "PBX unregister failed: ${e.javaClass.simpleName}")
                    }
                }
                unregisterFromGateway(appContext)
            },
            tellPhone = {
                val held = store.heldGeneration
                try {
                    WatchPhoneLink.phoneNodeId(appContext)?.let { node ->
                        val state = WatchPairingState(held ?: 0L, false)
                        WatchPhoneLink.send(appContext, node, WatchPaths.WATCH_SIGNED_OUT, state.toBytes())
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "The phone was not told: ${e.javaClass.simpleName}")
                }
                // A replayed pair message for the account just left must not bring it back.
                if (held != null) store.lastUnpairedGeneration = maxOf(store.lastUnpairedGeneration, held)
            },
            wipe = { wipe(appContext) },
        )
    }

    internal fun accountId(account: WatchAccountPayload): String =
        AccountId.of(account.apiUrl, account.tenantDomain, account.extension)

    /** The retry sign-in for the watch: only while an account exists, and only as the one that owns the removal. */
    fun removalReauth(context: Context): (PendingRemoval) -> String? {
        val appContext = context.applicationContext
        val store = WatchAccountStore(appContext)
        return signInAs(store) { apiUrl ->
            val client = PbxApiClient(apiUrl)
            WatchPbxAuth(store, { client }) { }.relogin()
        }
    }

    /** [removalReauth] with the login injected, so the match, mismatch and no-account branches are testable. */
    internal fun signInAs(store: WatchAccountStore, relogin: (apiUrl: String) -> String): (PendingRemoval) -> String? =
        RemovalReauth.forAccount(
            currentAccount = { store.account()?.let(::accountId) },
            signIn = { relogin(store.account()?.apiUrl ?: throw IllegalStateException("No account")) },
        )

    /** The order of a sign-out, not cancelable once started; [dispatcher] is replaced in tests. */
    internal suspend fun signOutSteps(
        unregister: suspend () -> Unit,
        tellPhone: () -> Unit,
        wipe: () -> Unit,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) = withContext(NonCancellable + dispatcher) {
        unregister()
        tellPhone()
        wipe()
    }

    /**
     * Best effort, bounded by [GATEWAY_TIMEOUT_MILLIS]: removes this watch from
     * the gateway, building an engine from the stored credentials when none is
     * running. A call still in flight at the timeout finishes in the background;
     * the caller wipes without waiting for it.
     */
    suspend fun unregisterFromGateway(context: Context) {
        val appContext = context.applicationContext
        val attempt = WatchScope.scope.async(Dispatchers.IO) {
            try {
                val engine = WatchEngine.current() ?: WatchEngine.ensureEngine(appContext) ?: return@async
                GatewayDeviceIds.of(appContext).unregister(engine)
            } catch (e: Throwable) {
                // Throwable: a native library that fails to load must not stop the wipe that follows.
                Log.w(TAG, "Gateway unregister failed: ${e.javaClass.simpleName}")
            }
        }
        if (withTimeoutOrNull(GATEWAY_TIMEOUT_MILLIS) { attempt.await() } == null) {
            Log.w(TAG, "Gateway unregister timed out")
        }
    }

    /**
     * Local only: drops the account and every credential first, then the
     * engine, and clears notifications. The account goes before the engine so
     * an engine still being built for [unregisterFromGateway] cannot delay it.
     */
    fun wipe(context: Context) {
        val appContext = context.applicationContext
        WatchAccountStore(appContext).wipe()
        com.solutions5060.aria.wear.directory.WatchDirectory.clear(appContext)
        WatchEngine.reset()
        appContext.getSystemService(NotificationManager::class.java)?.cancelAll()
        // The glance lives in the prefs file the wipe cleared; the tile and complication must not keep the old counts.
        GlanceUpdates.request(appContext)
        WatchStatus.refresh(appContext)
    }
}
