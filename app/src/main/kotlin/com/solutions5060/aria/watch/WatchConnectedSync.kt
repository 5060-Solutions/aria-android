package com.solutions5060.aria.watch

import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps the PBX told whether the paired watch is connected: on every link
 * change, and every 30 seconds while it is connected and the process is alive
 * (no service, no wakeups beyond that). Every tick re-reads whether the watch
 * is reachable, so a link that dropped without an event is reported as not
 * connected and the loop stops. A 404/422 (the route may not be deployed yet)
 * is logged and not retried until the next event; any other failure is retried
 * on the next tick, 30 s later (logged once per failure streak). Every link event
 * restarts the 30 s timer, and a disconnect supersedes an in-flight report (a
 * connect waits for the report in flight). A connected report is repeated at most
 * every 30 s; a link change, or a connect after a failed or canceled true, is sent
 * at once. Nothing here reaches the user.
 */
class WatchConnectedSync(
    private val store: WatchPairingStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    /**
     * POSTs the body for the given watch device id; throws on failure. Returns what the
     * PBX echoed, or null when the answer had none.
     */
    private val post: suspend (deviceId: String, body: String) -> WatchConnectedEcho?,
    private val log: (String) -> Unit,
    /** Whether the watch is reachable now (the Data Layer, reachable nodes only); null when unknown. */
    private val reachable: suspend () -> Boolean? = { null },
    /** Where the synchronous seq write runs; never the caller's (possibly Main) thread. */
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val lock = Mutex()
    private var connected = false
    private var lastReported: Boolean? = null
    private var lastReportMillis: Long? = null
    @Volatile private var loop: Job? = null
    private var refused = false

    /** A connected:true was sent and its outcome may be unknown (timeout, cancel): a disconnect must still report false. */
    private var attemptedTrue = false
    private var failureLogged = false
    private var supersededLogged = false

    /** The Data Layer link to the watch came up or went away. */
    suspend fun onLink(nowConnected: Boolean) {
        // A disconnect must not wait behind a slow connected report: cancel it first.
        if (!nowConnected) stopLoop()
        val firstReport = lock.withLock { apply(nowConnected) }
        // The connected report runs in the cancellable loop job; wait for its first pass.
        firstReport?.await()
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

    private suspend fun apply(nowConnected: Boolean): CompletableDeferred<Unit>? {
        connected = nowConnected
        refused = false
        stopLoop()
        if (nowConnected) return startLoop()
        evaluate()
        return null
    }

    /** The watch was turned off: report "not connected" once with [deviceId] and stop. */
    suspend fun onUnpaired(deviceId: String, send: suspend (deviceId: String, body: String) -> WatchConnectedEcho? = post) {
        stopLoop()
        lock.withLock {
            connected = false
            refused = false
            stopLoop()
            val needed = attemptedTrue || lastReported != false
            attemptedTrue = false
            lastReported = null
            lastReportMillis = null
            if (!needed) return
            try {
                send(deviceId, WatchConnectedReporter.body(deviceId, false, nextSeq()))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // Best effort: the PBX stops believing the last report after 120 s.
            }
        }
    }

    /** Hands out the next seq and persists it before anything is sent. */
    private suspend fun nextSeq(): Long {
        val seq = WatchConnectedReporter.nextSeq(clock(), store.lastSeq)
        // A synchronous disk write, and this can run on the caller's (possibly Main) thread.
        withContext(ioDispatcher) { store.lastSeq = seq }
        return seq
    }

    /** Starts the loop with an immediate first report, so every connected report can be canceled. */
    private fun startLoop(): CompletableDeferred<Unit> {
        val first = CompletableDeferred<Unit>()
        val job = scope.launch {
            val go = lock.withLock {
                evaluate()
                if (refused) loop = null
                !refused
            }
            first.complete(Unit)
            if (!go) return@launch
            while (isActive) {
                delay(WatchConnectedReporter.INTERVAL_MILLIS)
                if (!tick()) break
            }
        }
        // Also completes on any end of the job, even one canceled before its body ran.
        job.invokeOnCompletion { first.complete(Unit) }
        loop = job
        return first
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
    private suspend fun evaluate(retryStale: Boolean = true) {
        val deviceId = store.deviceId
        val paired = store.paired
        val now = clock()
        val last = if (attemptedTrue) true else lastReported
        if (!WatchConnectedReporter.shouldReport(paired, deviceId, connected, last, lastReportMillis, now)) return
        val hadAttempt = attemptedTrue
        if (connected) {
            attemptedTrue = true
            lastReportMillis = null
        }
        // Assigned here, under the lock and before the post starts, so a true that is
        // canceled or still in flight always carries a lower seq than the false after it.
        val seq = nextSeq()
        val echoed = try {
            post(deviceId!!, WatchConnectedReporter.body(deviceId, connected, seq))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is PbxApiClient.HttpException && (e.code == 404 || e.code == 422)) {
                // Not deployed, or not accepted: quiet, and not again until the next event.
                log("watch link report refused (${e.code})")
                refused = true
                // The PBX did not take this one. Report state stays as the last accepted
                // report left it, so a disconnect still takes back an accepted true.
                attemptedTrue = hadAttempt
                lastReportMillis = null
            } else if (!failureLogged) {
                // One line per failure streak; a success re-arms it.
                failureLogged = true
                log(
                    if (e is PbxApiClient.HttpException) "watch link report failed (${e.code})"
                    else "watch link report not sent: ${e.javaClass.simpleName}",
                )
            }
            return
        }
        failureLogged = false
        if (!connected) attemptedTrue = false
        lastReported = connected
        lastReportMillis = now
        if (echoed != null && echoed.seq > seq && echoed.connected != null) {
            // The PBX ignored this report as stale and holds the echoed state: remember
            // that, so a later drop still sends its false and a true is sent again.
            lastReported = echoed.connected
            attemptedTrue = echoed.connected
            if (!echoed.connected) lastReportMillis = null
        }
        // After the state above, so a cancel during the heal cannot lose an accepted report.
        // An echo of another seq means the PBX ignored this report because a newer one of
        // ours was already accepted. That is not a failure and needs no correction.
        if (echoed != null && echoed.seq != seq) {
            val echoedSeq = echoed.seq
            // Only our own counter is raised, never the PBX's state: if it fell behind (a
            // clock that moved back, restored prefs), the next report catches up. An echo
            // that cannot be a real seq (past 2^53, or more than a year ahead of the
            // clock) is not trusted: pinning the counter there would repeat one seq forever.
            var healed = false
            if (echoedSeq > seq && echoedSeq < WatchConnectedReporter.MAX_SEQ && echoedSeq <= now + MAX_AHEAD_MILLIS) {
                withContext(ioDispatcher) { store.lastSeq = echoedSeq }
                healed = true
            }
            if (!supersededLogged) {
                supersededLogged = true
                log("watch link report superseded")
            }
            // A disconnect the PBX ignored while it holds "connected": send it once more with
            // a fresh seq (above the healed counter). Never again if that is ignored too; the
            // PBX stops believing a report after 120 s.
            if (healed && retryStale && !connected && echoed.connected == true) evaluate(retryStale = false)
        } else {
            supersededLogged = false
        }
    }

    private companion object {
        const val MAX_AHEAD_MILLIS = 366L * 24 * 60 * 60 * 1000
    }
}
