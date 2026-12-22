package com.solutions5060.aria.service

import android.app.backup.BackupAgentHelper
import android.app.backup.FullBackupDataOutput
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import com.solutions5060.aria.AppScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Export one non-secret file, even if a future transport ignores the XML rules. */
class PhoneBackupAgent : BackupAgentHelper() {
    override fun onFullBackup(data: FullBackupDataOutput) {
        if (Build.VERSION.SDK_INT < 28) return
        val safeTransport = FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED or FLAG_DEVICE_TO_DEVICE_TRANSFER
        if (data.transportFlags and safeTransport == 0) return
        val marker = TransferPreferences.capture(this, AccountTransfer.local(this)) ?: return
        val file = TransferPreferences.file(this)
        try {
            file.writeText(marker.encode())
            fullBackupFile(file, data)
        } finally {
            file.delete()
        }
    }

    override fun onRestoreFile(
        data: ParcelFileDescriptor, size: Long, destination: File, type: Int, mode: Long, mtime: Long,
    ) {
        if (type == TYPE_FILE && size in 1L..TransferPreferences.MAX_BYTES &&
            destination.canonicalFile == TransferPreferences.file(this).canonicalFile &&
            !AccountSetup.provisioned(this)
        ) {
            super.onRestoreFile(data, size, destination, type, mode, mtime)
            return
        }
        // Drain rejected entries without allocating the declared size, closing
        // the system's descriptor or writing any unexpected file.
        ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(data.fileDescriptor)).use { input ->
            val block = ByteArray(8192)
            var remaining = size
            while (remaining > 0) {
                val count = input.read(block, 0, minOf(remaining, block.size.toLong()).toInt())
                if (count <= 0) break
                remaining -= count
            }
        }
    }

    override fun onRestoreFinished() {
        super.onRestoreFinished()
        // The OS may immediately end this process. Persist the account before returning
        // and let a normal app process handle Firebase, Telecom and the native engines.
        try {
            val saved = runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(15_000) { AccountTransfer.restore(this@PhoneBackupAgent) }
            }
            if (saved == RestoreOutcome.SAVED ||
                (saved != RestoreOutcome.NEEDS_LOCK && AccountTransfer.allowOneNetworkRetry(this))
            ) {
                RestoreRegistrationJob.enqueue(this)
            }
        } catch (_: Exception) {
            // Android can restrict providers or job scheduling during setup.
            // The first normal activity still retries using the transferred key.
        }
    }
}

/** No credential, endpoint or user identity is passed through JobScheduler. */
class RestoreRegistrationJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!AccountSetup.provisioned(this) && !AccountTransfer.awaitingNetwork(this)) return false
        val app = application
        running = AppScope.scope.launch {
            val connected = runCatching {
                if (!AccountSetup.provisioned(app)) {
                    val saved = withTimeoutOrNull(20_000) { AccountTransfer.restore(app, retry = true) }
                    if (saved != RestoreOutcome.SAVED) return@runCatching false
                    PhoneLines.restore(app)
                }
                EngineManager.ensureEngine(app) != null
            }.getOrDefault(false)
            ensureActive()
            if (connected) PhoneLines.refresh()
            // A revoked key or denied line must not cause a retry loop.
            jobFinished(params, !connected && AccountSetup.provisioned(app))
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return AccountSetup.provisioned(this) || AccountTransfer.awaitingNetwork(this)
    }

    companion object {
        internal const val JOB_ID = 506002
        fun enqueue(context: Context) {
            val service = ComponentName(context, RestoreRegistrationJob::class.java)
            context.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(JOB_ID, service).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build(),
            )
        }
    }
}
