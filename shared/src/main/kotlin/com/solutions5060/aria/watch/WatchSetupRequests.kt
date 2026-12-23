package com.solutions5060.aria.watch

import kotlinx.coroutines.CancellationException

/** The "Set up Aria on your watch?" notification. */
interface WatchSetupNotifier {
    /** Asks; its action pairs [watch]. */
    fun offer(watch: WatchNode): Boolean

    fun settingUp(watch: WatchNode)

    fun failed(watch: WatchNode, error: WatchPairError?)

    fun cancel()
}

/**
 * A watch's "Set up on your phone" request, and the notification action that
 * answers it. The request only posts the notification; pairing waits for the
 * user's tap on the phone.
 */
class WatchSetupRequests(
    private val link: WatchLink,
    private val signedIn: () -> Boolean,
    /** Whether a notification can be shown (POST_NOTIFICATIONS granted and the app's notifications on). */
    private val canNotify: () -> Boolean,
    private val notifier: WatchSetupNotifier,
    /** Pairs the watch with this node id and returns how it ended. */
    private val pair: suspend (nodeId: String) -> WatchPairingStatus,
    /** Whether a pairing is running now; a request then leaves its progress notification alone. */
    private val pairing: () -> Boolean = { false },
) {
    suspend fun onSetupRequest(nodeId: String) {
        // A concurrent automatic setup may have no visible notification. Only direct
        // the user to an alert that was actually posted for this request.
        val answer = if (signedIn() && canNotify() && !pairing() && offer(nodeId)) {
            WatchSetupAnswer.NOTIFIED
        } else {
            WatchSetupAnswer.OPEN_PHONE
        }
        try {
            link.send(nodeId, WatchPaths.SETUP_REQUEST_RESULT, answer.toBytes())
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // The watch falls back to "open Aria on your phone" when no answer comes.
        }
    }

    /** The notification's "Set up" action. */
    suspend fun onSetUpTapped(nodeId: String, displayName: String) {
        val watch = WatchNode(nodeId, displayName)
        notifier.settingUp(watch)
        var settled = false
        try {
            when (val result = pair(nodeId)) {
                // Off: the user turned the watch off (or signed out) while it was being set up.
                is WatchPairingStatus.Paired, WatchPairingStatus.Off -> notifier.cancel()
                is WatchPairingStatus.Failed -> notifier.failed(watch, result.error)
                else -> notifier.failed(watch, WatchPairError.NETWORK)
            }
            settled = true
        } finally {
            // Never leave "Setting up your watch…" behind.
            if (!settled) notifier.cancel()
        }
    }

    private suspend fun offer(nodeId: String): Boolean {
        val watch = nodeFor(nodeId)
        return signedIn() && canNotify() && !pairing() && notifier.offer(watch)
    }

    private suspend fun nodeFor(nodeId: String): WatchNode {
        val known = try {
            link.reachableNodes().firstOrNull { it.id == nodeId }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
        return known ?: WatchNode(nodeId, "")
    }
}
