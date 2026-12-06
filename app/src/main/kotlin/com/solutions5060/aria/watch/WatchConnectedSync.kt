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
 * change, and every 30 seconds while it is connected and the process is alive
 * (no service, no wakeups beyond that). Every tick re-reads whether the watch
 * is reachable, so a link that dropped without an event is reported as not
 * connected and the loop stops. A 404/422 (the route may not be deployed yet)
 * is logged and not retried until the next event; any other failure is retried
 * on the next tick, 30 s later. Nothing here reaches the user.
 */
class WatchConnectedSync(
    private val store: WatchPairingStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    /** POSTs the body for the given watch device id; throws on failure. */
    private val post: suspend (deviceId: String, body: String) -> Unit,
    private val log: (String) -> Unit,
    /** Whether the watch is reachable now (the Data Layer, reachable nodes only); null when unknown. */
    private val reachable: suspend () -> Boolean? = { null },
) {
    private val lock = Mutex()
    private var connected = false
    private var lastReported: Boolean? = null
    private var lastReportMillis: Long? = null
    @Volatile private var loop: Job? = null
    private var refused = false

    /** The Data Layer link to the watch came up or went away. */
    suspend fun onLink(nowConnected: Boolean) {
        // A disconnect must not wait behind a slow connected report: cancel it first.
        if (!nowConnected) stopLoop()
        lock.withLock { apply(nowConnected) }
    }

    /** The Data Layer said something changed: ask what is reachable, falling back to [fallback]. */
    suspend fun onLinkEvent(fallback: Boolean) {
        val now = try {
            reachable()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
        onLink(now ?: fallback)
    }

    private suspend fun apply(nowConnected: Boolean) {
        connected = nowConnected
        refused = false
        evaluate()
        if (nowConnected && !refused) startLoop() else stopLoop()
    }

    /** The watch was turned off: report "not connected" once with [deviceId] and stop. */
    suspend fun onUnpaired(deviceId: String, send: suspend (deviceId: String, body: String) -> Unit = post) {
        stopLoop()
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
                // Best effort: the PBX stops believing the last report after 120 s.
            }
        }
    }

    private fun startLoop() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                delay(WatchConnectedReporter.INTERVAL_MILLIS)
                if (!tick()) break
            }
        }
    }

    private fun stopLoop() {
        loop?.cancel()
        loop = null
    }

    /** One scheduled check; false ends the loop (the watch is no longer reachable or paired). */
    private suspend fun tick(): Boolean = lock.withLock {
        val stillThere = try {
            reachable()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
        if (stillThere == false || !store.paired) {
            connected = false
            refused = false
            evaluate()
            loop = null
            return@withLock false
        }
        evaluate()
        if (refused) {
            // Nothing more to send until the next link event restarts the loop.
            loop = null
            return@withLock false
        }
        true
    }

    /** Posts when due; a failed attempt is retried by the next tick, a refused one waits for the next event. */
    private suspend fun evaluate() {
        val deviceId = store.deviceId
        val paired = store.paired
        val now = clock()
        if (!WatchConnectedReporter.shouldReport(paired, deviceId, connected, lastReported, lastReportMillis, now)) return
        try {
            post(deviceId!!, WatchConnectedReporter.body(deviceId, connected))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is PbxApiClient.HttpException && (e.code == 404 || e.code == 422)) {
                // Not deployed, or not accepted: quiet, and not again until the next event.
                log("watch link report refused (${e.code})")
                refused = true
                lastReported = connected
                lastReportMillis = now
            } else {
                log(
                    if (e is PbxApiClient.HttpException) "watch link report failed (${e.code})"
                    else "watch link report not sent: ${e.javaClass.simpleName}",
                )
            }
            return
        }
        lastReported = connected
        lastReportMillis = now
    }
}
