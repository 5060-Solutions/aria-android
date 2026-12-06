package com.solutions5060.aria.pbx

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.solutions5060.aria.security.SecurePrefs
import java.util.concurrent.TimeUnit

/** [PendingRemovalStore] over (encrypted) preferences: one JSON value per device id. */
class PrefsPendingRemovalStore(private val prefs: () -> SharedPreferences) : PendingRemovalStore {
    override fun save(removal: PendingRemoval) {
        prefs().edit().putString(key(removal.deviceId), removal.toJson()).apply()
    }

    override fun get(deviceId: String): PendingRemoval? =
        prefs().getString(key(deviceId), null)?.let { PendingRemoval.fromJson(it) }

    override fun clear(deviceId: String) {
        prefs().edit().remove(key(deviceId)).apply()
    }

    private fun key(deviceId: String) = "removal_$deviceId"
}

/** One unique job per device id (a second request keeps the first), run only with a network, backing off exponentially. */
class WorkManagerRemovalScheduler(context: Context) : RemovalScheduler {
    private val appContext = context.applicationContext

    override fun schedule(deviceId: String) {
        val request = OneTimeWorkRequestBuilder<DeviceRemovalWorker>()
            .setInputData(workDataOf(DeviceRemovalWorker.KEY_DEVICE_ID to deviceId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(uniqueName(deviceId), ExistingWorkPolicy.KEEP, request)
    }

    companion object {
        private const val BACKOFF_SECONDS = 30L

        fun uniqueName(deviceId: String) = "remove-device-$deviceId"
    }
}

/**
 * Lets the app that owns an account offer a fresh JWT to a background retry whose JWT was refused:
 * set once at process start, null (the default) where no account can sign in again.
 */
object RemovalReauth {
    @Volatile
    var provider: ((PendingRemoval) -> String?)? = null

    /**
     * A provider that signs in only as the account that owns the removal: [currentAccount] is the
     * [AccountId] of whoever is signed in now (null for nobody) and [signIn] returns a fresh JWT for
     * them. A removal of another account's device, or one with no known owner, gets null.
     */
    fun forAccount(currentAccount: () -> String?, signIn: () -> String): (PendingRemoval) -> String? = { removal ->
        val owner = removal.account
        if (owner != null && owner == currentAccount()) signIn() else null
    }
}

/** The removal service for the app's own storage and WorkManager. */
fun DeviceRemovals.Companion.of(context: Context): DeviceRemovals {
    val appContext = context.applicationContext
    return DeviceRemovals(
        store = PrefsPendingRemovalStore { SecurePrefs.removals(appContext) },
        scheduler = WorkManagerRemovalScheduler(appContext),
        reauth = { removal -> RemovalReauth.provider?.invoke(removal) },
        log = { Log.w("DeviceRemoval", it) },
    )
}

/**
 * Retries a removal in the background. Only the device id travels in the work data (WorkManager's
 * database is not encrypted); the API URL and JWT come from the encrypted pending record.
 */
class DeviceRemovalWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val deviceId = inputData.getString(KEY_DEVICE_ID) ?: return Result.success()
        val finished = DeviceRemovals.of(applicationContext).runPending(deviceId, runAttemptCount)
        return if (finished) Result.success() else Result.retry()
    }

    companion object {
        const val KEY_DEVICE_ID = "device_id"
    }
}
