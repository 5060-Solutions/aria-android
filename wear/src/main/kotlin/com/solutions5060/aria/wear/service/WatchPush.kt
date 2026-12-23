package com.solutions5060.aria.wear.service

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.tasks.Tasks
import com.google.firebase.messaging.FirebaseMessaging
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.account.NeedsPairingException
import com.solutions5060.aria.wear.account.WatchAccountChanges
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.status.WatchStatus
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Keep setup independent of Firebase provisioning. Work data contains no credentials or tokens. */
internal object WatchPush {
    private const val WORK = "aria-wear-push"

    // The PBX and gateway currently use FCM registration tokens. The opt-in register() API returns
    // an installation ID through onRegistered instead and needs a coordinated server migration.
    fun fetchToken(): String = try {
        Tasks.await(FirebaseMessaging.getInstance().token, 2L, TimeUnit.SECONDS).orEmpty()
    } catch (e: Exception) {
        Log.w("WatchPush", "FCM token unavailable: ${e.javaClass.simpleName}")
        ""
    }

    /** Covers a process exit after registration and retries exhausted while the watch was offline. */
    fun resumePending(context: Context) {
        val store = WatchAccountStore(context)
        if (store.pushSyncPending && !store.needsPairing && store.pbxDeviceId != null) schedule(context)
    }

    fun schedule(context: Context, replace: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<WatchPushWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.SECONDS)
            .build()
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
    }
}

class WatchPushWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = WatchAccountChanges.serialized {
        val app = applicationContext
        val store = WatchAccountStore(app)
        // A failed initial registration belongs to the phone pairing flow. Do not revive it.
        if (store.gatewayDeviceId.isNullOrBlank()) return@serialized Result.success()
        val sync = WatchPushSync(
            store = store,
            fetch = WatchPush::fetchToken,
            updatePbx = { id, token ->
                WatchApi.auth(app).withAuth { WatchApi.client(app).updatePushToken(it, id, token) }
            },
            updateGateway = { WatchEngine.updatePush(app, it) },
            onFailure = { Log.w("WatchPush", "Push update failed: ${it.javaClass.simpleName}") },
        )
        val done = sync.run()
        WatchStatus.refresh(app)
        if (done || runAttemptCount >= 7) Result.success() else Result.retry()
    }
}

/**
 * Update the device the phone paired, never create another one. A delayed callback (including
 * after sign-out) looks up the current installation token and the current account under one lock.
 */
internal class WatchPushSync(
    private val store: WatchAccountStore,
    private val fetch: () -> String,
    private val updatePbx: (String, String) -> Unit,
    private val updateGateway: (String) -> Boolean,
    private val onFailure: (Exception) -> Unit = {},
) {
    /** True if work can stop, false to retry on the next backoff. */
    fun run(): Boolean {
        if (store.needsPairing || store.account() == null || store.gatewayToken == null) return true
        val id = store.pbxDeviceId ?: return true
        val token = fetch()
        if (token.isNotBlank() && token == store.pushToken && !store.pushSyncPending) return true
        store.pushSyncPending = true
        if (token.isBlank()) return false
        return try {
            updatePbx(id, token)
            // A cold gateway engine will register with this token.
            store.pushToken = token
            if (!updateGateway(token)) return false
            store.pushSyncPending = false
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is NeedsPairingException || e is PbxApiClient.HttpException && e.code in listOf(401, 403, 404)) {
                store.needsPairing = true
                true
            } else {
                onFailure(e)
                false
            }
        }
    }
}
