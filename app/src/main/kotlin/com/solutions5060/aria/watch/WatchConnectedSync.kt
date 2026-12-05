package com.solutions5060.aria.watch

import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the PBX told whether the paired watch is connected: on every link
 * change, and every 4 minutes while it is connected and the process is alive
 * (no service, no wakeups beyond that). A 404/422 (the route may not be
 * deployed yet) is logged once and not retried until the next event; a
 * network error is retried on the next tick. Nothing here reaches the user.
 */
class WatchConnectedSync(
    private val store: WatchPairingStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    /** POSTs the body for the given watch device id; throws on failure. */
    private val post: suspend (deviceId: String, body: String) -> Unit,
    private val log: (String) -> Unit,
) {
    private val lock = Mutex()
    private var connected = false
    private var lastReported: Boolean? = null
    private var lastReportMillis: Long? = null
    private var loop: Job? = null
    private var refused = false

    /** The Data Layer link to the watch came up or went away. */
    suspend fun onLink(nowConnected: Boolean) {
        lock.withLock {
            connected = nowConnected
            refused = false
            if (nowConnected) startLoop() else stopLoop()
            evaluate()
        }
    }

    /** The watch was turned off: report "not connected" once with [deviceId] and stop. */
    suspend fun onUnpaired(deviceId: String, send: suspend (deviceId: String, body: String) -> Unit = post) {
        lock.withLock {
            connected = false
            refused = false
            stopLoop()
            val needed = lastReported != false
            lastReported = null
            lastReportMillis = null
            if (!needed) return
            try {
                send(deviceId, WatchConnectedReporter.body(deviceId, false))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // Best effort: the PBX stops believing the last report after 600 s.
            }
        }
    }

    private fun startLoop() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                delay(WatchConnectedReporter.INTERVAL_MILLIS)
                lock.withLock { if (!refused) evaluate() }
            }
        }
    }

    private fun stopLoop() {
        loop?.cancel()
        loop = null
    }

    private suspend fun evaluate() {
        val deviceId = store.deviceId
        val paired = store.paired
        if (!paired) stopLoop()
        val now = clock()
        if (!WatchConnectedReporter.shouldReport(paired, deviceId, connected, lastReported, lastReportMillis, now)) return
        try {
            post(deviceId!!, WatchConnectedReporter.body(deviceId, connected))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is PbxApiClient.HttpException) {
                // Not deployed, or not accepted: quiet, and not again until the next event.
                log("watch link report refused (${e.code})")
                refused = true
                lastReported = connected
                lastReportMillis = now
            } else {
                log("watch link report not sent: ${e.javaClass.simpleName}")
            }
            return
        }
        lastReported = connected
        lastReportMillis = now
    }
}
