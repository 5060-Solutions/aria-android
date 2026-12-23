package com.solutions5060.aria.watch

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** A connected watch that has Aria installed. */
data class WatchNode(val id: String, val displayName: String)

/** The Data Layer, as far as pairing needs it. */
interface WatchLink {
    /** The nearest connected node with [WatchPaths.CAPABILITY_WATCH], or null. */
    suspend fun watchNode(): WatchNode?

    /** Every reachable node with [WatchPaths.CAPABILITY_WATCH]. */
    suspend fun reachableNodes(): List<WatchNode>

    suspend fun send(nodeId: String, path: String, bytes: ByteArray)

    /** Publishes the pairing state as a data item at [WatchPaths.PAIRING_STATE], urgent. */
    suspend fun putState(state: WatchPairingState)
}

/** What the phone remembers about its watch. [generation] must survive an unpair. */
interface WatchPairingStore {
    var generation: Long
    var deviceId: String?
    var paired: Boolean
    var watchName: String?

    /** The Data Layer node id of the paired watch; null for pairings made before it was kept. */
    var nodeId: String?

    /**
     * The last `watch_connected.seq` handed out. Written synchronously (commit) before a
     * report is sent, so a restart, a kill or a clock that moved back can never repeat or
     * lower a seq; the setter blocks on disk, so call it off the Main thread. Not a secret.
     */
    var lastSeq: Long
}

/**
 * Whether the paired watch is among [reachableIds]. Without a stored node id
 * (a pairing made before it was kept) any reachable Aria watch counts.
 */
fun pairedWatchReachable(pairedNodeId: String?, reachableIds: Collection<String>): Boolean =
    if (pairedNodeId == null) reachableIds.isNotEmpty() else pairedNodeId in reachableIds

sealed interface WatchPairingStatus {
    data object NoWatch : WatchPairingStatus

    data object Off : WatchPairingStatus

    data object Pairing : WatchPairingStatus

    /** A failed attempt before delivery can leave the previous pairing intact. */
    data class Paired(val watchName: String, val setupError: WatchPairError? = null) : WatchPairingStatus

    data class Failed(val error: WatchPairError?) : WatchPairingStatus
}

class WatchPairingController(
    private val link: WatchLink,
    private val store: WatchPairingStore,
    private val account: (generation: Long) -> WatchAccountPayload?,
    private val unregisterOnPbx: (deviceId: String) -> Unit,
    private val clock: () -> Long,
    /** Best effort: tells the PBX the watch is no longer connected (before its device is removed). */
    private val announceUnpaired: suspend (deviceId: String) -> Unit = {},
    private val pairTimeoutMillis: Long = 60_000L,
    /** A notification can outlive the active login and the phone may lock during discovery. */
    private val mayShareAccount: () -> Boolean = { true },
    /** Runs the cleanup for a pair result nobody is waiting for, off the caller's thread. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private class Pending(val nodeId: String, val generation: Long, val result: CompletableDeferred<WatchPairResult>)

    @Volatile
    private var pending: Pending? = null

    private val _status = MutableStateFlow(initialStatus())
    val status: StateFlow<WatchPairingStatus> = _status.asStateFlow()

    private fun initialStatus(): WatchPairingStatus =
        if (store.paired) WatchPairingStatus.Paired(store.watchName.orEmpty()) else WatchPairingStatus.Off

    /** Looks for a watch again and updates the status; a pairing in progress is left alone. */
    suspend fun refresh() {
        val before = _status.value
        if (before == WatchPairingStatus.Pairing) return
        val node = nodeOrNull()
        val next = when {
            store.paired -> WatchPairingStatus.Paired(store.watchName ?: node?.displayName.orEmpty())
            node == null -> WatchPairingStatus.NoWatch
            else -> WatchPairingStatus.Off
        }
        // A late discovery must not replace a pairing that started or failed while we waited.
        _status.compareAndSet(before, next)
    }

    private val pairLock = Mutex()

    // A late PBX device ID may also be the ID assigned to the next attempt.
    // Cleanup must wait for that attempt to settle. Keep this separate from
    // pairLock so a user tapping during cleanup still starts a real pairing.
    private val registrationLock = Mutex()

    /**
     * Sends the account to the watch and waits for its answer, up to the timeout.
     * [nodeId] picks the watch (the one a card or a setup request named); without
     * it, the nearest watch with Aria. A call while a pairing is running waits for
     * that one and returns without pairing again (a card tap and a notification
     * tap at the same time pair once). A watch that is already paired (the same
     * one after its data was cleared, or another) is unpaired first, so its PBX
     * device is removed rather than left behind. Returns false when this call only
     * joined another pairing.
     */
    suspend fun pair(nodeId: String? = null): Boolean {
        if (!pairLock.tryLock()) {
            pairLock.withLock { }
            return false
        }
        try {
            registrationLock.withLock { pairLocked(nodeId) }
        } finally {
            pairLock.unlock()
        }
        return true
    }

    /** The node id of the paired watch, or null. */
    val pairedNodeId: String? get() = if (store.paired) store.nodeId else null

    private suspend fun pairLocked(nodeId: String?) {
        val node = if (nodeId == null) nodeOrNull() else reachableOrNull(nodeId)
        if (node == null) {
            // A named watch that went out of reach is a failure the user can retry; with
            // no watch named, there is simply no watch.
            _status.value = when {
                store.paired -> WatchPairingStatus.Paired(store.watchName.orEmpty(), WatchPairError.NETWORK)
                nodeId == null -> WatchPairingStatus.NoWatch
                else -> WatchPairingStatus.Failed(WatchPairError.NETWORK)
            }
            return
        }
        // Do not remove a working device if this phone no longer has permission to send
        // its account. Check again after the asynchronous removal, just before delivery.
        if (!mayShareAccount()) {
            _status.value = if (store.paired) {
                WatchPairingStatus.Paired(store.watchName.orEmpty(), WatchPairError.SIGN_IN_FAILED)
            } else {
                WatchPairingStatus.Failed(WatchPairError.SIGN_IN_FAILED)
            }
            return
        }
        if (store.paired || store.deviceId != null) unpair()
        val generation = WatchPairingRules.nextGeneration(store.generation, clock())
        val payload = if (mayShareAccount()) account(generation) else null
        if (payload == null) {
            _status.value = WatchPairingStatus.Failed(WatchPairError.SIGN_IN_FAILED)
            return
        }
        store.generation = generation
        val waiting = Pending(node.id, generation, CompletableDeferred())
        pending = waiting
        _status.value = WatchPairingStatus.Pairing
        try {
            link.send(node.id, WatchPaths.PAIR, payload.toBytes())
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            finishFailed(waiting, WatchPairError.NETWORK)
            return
        }
        val result = try {
            withTimeoutOrNull(pairTimeoutMillis) { waiting.result.await() }
        } catch (e: CancellationException) {
            // unpair() canceled this pairing (Settings switch, sign-out) and has already
            // cleaned up; only a cancel of the caller itself goes on up.
            currentCoroutineContext().ensureActive()
            return
        }
        if (pending === waiting) pending = null
        when {
            result == null -> finishFailed(waiting, WatchPairError.NETWORK)
            result.error != null || result.deviceId == null ->
                finishFailed(waiting, result.error ?: WatchPairError.REJECTED)
            else -> {
                store.deviceId = result.deviceId
                store.watchName = node.displayName
                store.nodeId = node.id
                store.paired = true
                _status.value = WatchPairingStatus.Paired(node.displayName)
                try {
                    link.putState(WatchPairingState(generation, true))
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    // The watch is paired; it reads the state again when it connects.
                }
            }
        }
    }

    /**
     * The watch may hold the account anyway (a late answer, a message that did
     * arrive), so tell it to forget this generation; it also rejects a late pair.
     */
    private suspend fun finishFailed(waiting: Pending, error: WatchPairError) {
        if (pending === waiting) pending = null
        store.paired = false
        _status.value = WatchPairingStatus.Failed(error)
        publishUnpaired(waiting.generation)
    }

    private suspend fun publishUnpaired(generation: Long) {
        try {
            link.putState(WatchPairingState(generation, false))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // No Data Layer: nothing more to do from here.
        }
    }

    /**
     * The watch's answer to [pair]. An answer nobody is waiting for (late, from
     * an older generation, or after the process restarted) that carries a device
     * the phone does not consider paired is cleaned up: the device is removed on
     * the PBX and the watch is told to forget that generation.
     */
    fun onPairResult(nodeId: String, result: WatchPairResult) {
        val waiting = pending
        if (waiting != null && waiting.generation == result.generation) {
            if (waiting.nodeId != nodeId) return
            waiting.result.complete(result)
            return
        }
        val deviceId = result.deviceId ?: return
        scope.launch {
            registrationLock.withLock {
                if (store.paired && store.deviceId == deviceId) return@withLock
                try {
                    unregisterOnPbx(deviceId)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    // Best effort; the watch wipes itself when it sees the state below.
                }
                if (!store.paired) publishUnpaired(maxOf(result.generation, store.generation))
            }
        }
    }

    /**
     * Turns the watch off: removes its device on the PBX first (that must not
     * wait for the watch), then publishes the unpaired state, which reaches the
     * watch whenever it is next connected. Each step runs even if the one
     * before failed. [unregister] lets sign-out use values captured before the
     * account is cleared. Nothing happens when no watch is paired or pairing.
     */
    suspend fun unpair(
        unregister: (deviceId: String) -> Unit = unregisterOnPbx,
        announce: suspend (deviceId: String) -> Unit = announceUnpaired,
    ) {
        if (pending == null && store.deviceId == null && !store.paired) return
        pending?.result?.cancel()
        pending = null
        store.deviceId?.let { id ->
            try {
                announce(id)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
            try {
                unregister(id)
            } catch (_: Exception) {
                // Best effort: the state below still reaches the watch.
            }
        }
        store.generation = WatchPairingRules.nextGeneration(store.generation, clock())
        try {
            link.putState(WatchPairingState(store.generation, false))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // No Data Layer: the phone still turns the watch off locally.
        }
        clearPairing()
    }

    /**
     * The watch signed itself out: turn the switch off, unless a newer pairing exists.
     * Returns true when that unpaired the watch.
     */
    fun onWatchSignedOut(nodeId: String, state: WatchPairingState): Boolean {
        if (store.nodeId != null && store.nodeId != nodeId) return false
        if (!store.paired || !WatchPairingRules.mustWipe(state, store.generation)) return false
        val id = store.deviceId
        clearPairing()
        if (id != null) {
            scope.launch {
                try {
                    announceUnpaired(id)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                }
            }
        }
        return true
    }

    private fun clearPairing() {
        store.deviceId = null
        store.nodeId = null
        store.paired = false
        _status.value = WatchPairingStatus.Off
    }

    private suspend fun reachableOrNull(nodeId: String): WatchNode? = try {
        link.reachableNodes().firstOrNull { it.id == nodeId }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        null
    }

    private suspend fun nodeOrNull(): WatchNode? = try {
        link.watchNode()
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        null
    }
}
