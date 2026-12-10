package com.solutions5060.aria.watch

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The home card: "Use Aria on your <watch>?", with its progress or failure. */
data class WatchSetupCard(val watch: WatchNode, val busy: Boolean, val error: WatchPairError?)

/** When the phone offers to set up a watch, and when Settings shows the Watch section. */
object WatchSetupRules {
    /**
     * The card for the first connected watch with Aria that the user has not
     * answered "Not now" for; none while a watch is paired. A watch is only offered,
     * never paired: that always takes the user's tap.
     */
    fun card(watches: List<WatchNode>, status: WatchPairingStatus, dismissed: Set<String>): WatchSetupCard? {
        if (status is WatchPairingStatus.Paired) return null
        val watch = watches.firstOrNull { it.id !in dismissed } ?: return null
        return WatchSetupCard(
            watch = watch,
            busy = status == WatchPairingStatus.Pairing,
            error = (status as? WatchPairingStatus.Failed)?.let { it.error ?: WatchPairError.NETWORK },
        )
    }

    /** Settings shows "Watch" only with a watch with Aria connected, a paired watch, or a pairing under way. */
    fun showSettings(watches: List<WatchNode>, status: WatchPairingStatus): Boolean =
        watches.isNotEmpty() || status is WatchPairingStatus.Paired || status == WatchPairingStatus.Pairing
}

/** The watches the user answered "Not now" for, by Data Layer node id. */
interface WatchSetupDismissals {
    fun dismissed(): Set<String>

    fun dismiss(nodeId: String)
}

/** The home card's state and its two buttons. */
class WatchSetupOffer(
    private val watches: StateFlow<List<WatchNode>>,
    private val status: StateFlow<WatchPairingStatus>,
    private val dismissals: WatchSetupDismissals,
    private val pair: suspend (nodeId: String) -> Unit,
) {
    private val dismissed = MutableStateFlow(dismissals.dismissed())

    fun card(scope: CoroutineScope): StateFlow<WatchSetupCard?> =
        combine(watches, status, dismissed) { w, s, d -> WatchSetupRules.card(w, s, d) }
            .stateIn(scope, SharingStarted.Eagerly, WatchSetupRules.card(watches.value, status.value, dismissed.value))

    /** "Not now": this watch is not offered again; a different watch is. */
    fun notNow(nodeId: String) {
        dismissals.dismiss(nodeId)
        dismissed.value = dismissals.dismissed()
    }

    /** "Set up": pairs this watch. */
    suspend fun setUp(nodeId: String) = pair(nodeId)
}

/** The "Set up Aria on your watch?" notification. */
interface WatchSetupNotifier {
    /** Asks; its action pairs [watch]. */
    fun offer(watch: WatchNode)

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
        val answer = if (signedIn() && canNotify()) {
            if (!pairing()) notifier.offer(nodeFor(nodeId))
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
