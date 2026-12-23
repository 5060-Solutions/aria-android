package com.solutions5060.aria.watch

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The home card: "Use Aria on <watch>?" ([installed]), with its progress or failure,
 * or "Get Aria on <watch>" when the watch does not have Aria yet.
 */
data class WatchSetupCard(
    val watch: WatchNode,
    val busy: Boolean,
    val error: WatchPairError?,
    val installed: Boolean = true,
)

/** What Settings says about the watch and which actions are safe to offer. */
sealed interface WatchSettingsStatus {
    /** No watch is connected to this phone. */
    data object NoWatch : WatchSettingsStatus

    /** A failed Data Layer query does not mean the app is missing. */
    data object Unavailable : WatchSettingsStatus

    /** A watch is connected but does not have Aria: "Install on watch". */
    data class NotInstalled(val watch: WatchNode) : WatchSettingsStatus

    /** A watch with Aria is connected and not paired: "Set up" (or "Try again" after [error]). */
    data class Ready(val watch: WatchNode, val error: WatchPairError? = null) : WatchSettingsStatus

    /** A watch with Aria is connected, but nobody is signed in on this phone: no action. */
    data class SignInFirst(val watch: WatchNode) : WatchSettingsStatus

    data object SettingUp : WatchSettingsStatus

    /** A reinstalled watch can ask for setup while this phone still remembers its pairing. */
    data class Paired(
        val watchName: String,
        val reconnect: WatchNode? = null,
        val install: WatchNode? = null,
        val error: WatchPairError? = null,
    ) : WatchSettingsStatus
}

/** When the phone offers to set up a watch, what Settings shows, and when a watch is set up on its own. */
object WatchSetupRules {
    /**
     * The card for the first connected watch the user has not answered "Not now"
     * for: a watch with Aria first ("Use Aria on <watch>?"), otherwise one without
     * it ("Get Aria on <watch>"). None while a watch is paired. [watches] are the
     * watches with Aria, [connected] every connected watch.
     */
    fun card(
        watches: List<WatchNode>,
        status: WatchPairingStatus,
        dismissed: Set<String>,
        connected: List<WatchNode> = watches,
    ): WatchSetupCard? {
        if (status is WatchPairingStatus.Paired) return null
        val withAria = watches.firstOrNull { it.id !in dismissed }
        if (withAria != null) {
            return WatchSetupCard(
                watch = withAria,
                busy = status == WatchPairingStatus.Pairing,
                error = (status as? WatchPairingStatus.Failed)?.let { it.error ?: WatchPairError.NETWORK },
            )
        }
        // While a pairing runs, never swap its card for an install offer.
        if (status == WatchPairingStatus.Pairing) return null
        val ariaIds = watches.mapTo(HashSet()) { it.id }
        val missing = connected.firstOrNull { it.id !in ariaIds && it.id !in dismissed } ?: return null
        return WatchSetupCard(watch = missing, busy = false, error = null, installed = false)
    }

    /** What the Watch section says; it always shows, even with no watch at all. */
    fun settings(
        watches: List<WatchNode>,
        connected: List<WatchNode>,
        status: WatchPairingStatus,
        signedIn: Boolean = true,
        pairedNodeId: String? = null,
        unavailable: Boolean = false,
    ): WatchSettingsStatus {
        when (status) {
            is WatchPairingStatus.Paired -> {
                val match = watches.firstOrNull { it.id == pairedNodeId }
                val missing = if (match == null && !unavailable) connected.firstOrNull { it.id == pairedNodeId } else null
                return WatchSettingsStatus.Paired(
                    status.watchName,
                    reconnect = match?.takeIf { signedIn && !unavailable },
                    install = missing,
                    error = status.setupError,
                )
            }
            WatchPairingStatus.Pairing -> return WatchSettingsStatus.SettingUp
            else -> Unit
        }
        if (unavailable) return WatchSettingsStatus.Unavailable
        val error = (status as? WatchPairingStatus.Failed)?.let { it.error ?: WatchPairError.NETWORK }
        watches.firstOrNull()?.let {
            // Setting up hands this phone's account over: there is none to hand while signed out.
            return if (signedIn) WatchSettingsStatus.Ready(it, error) else WatchSettingsStatus.SignInFirst(it)
        }
        val ariaIds = watches.mapTo(HashSet()) { it.id }
        connected.firstOrNull { it.id !in ariaIds }?.let { return WatchSettingsStatus.NotInstalled(it) }
        return WatchSettingsStatus.NoWatch
    }

    /**
     * The watch to set up without a tap, or null: automatic setup is on, someone is
     * signed in, the phone is unlocked, nothing is paired or pairing, and the watch
     * has Aria, was not turned down ("Not now", "Remove" or a sign-out on the watch) and
     * was not tried already in this run. After a failure, by hand or not, it waits for
     * the user's "Try again".
     */
    fun autoSetup(
        watches: List<WatchNode>,
        status: WatchPairingStatus,
        enabled: Boolean,
        signedIn: Boolean,
        unlocked: Boolean,
        dismissed: Set<String>,
        attempted: Set<String>,
    ): WatchNode? {
        if (!enabled || !signedIn || !unlocked) return null
        if (status !is WatchPairingStatus.Off && status != WatchPairingStatus.NoWatch) return null
        return watches.firstOrNull { it.id !in dismissed && it.id !in attempted }
    }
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
    /** Every connected watch, with Aria or not. */
    private val connected: StateFlow<List<WatchNode>> = watches,
) {
    private val dismissed = MutableStateFlow(dismissals.dismissed())

    /** The watches turned down ("Not now" or "Remove"), as they change. */
    val turnedDown: StateFlow<Set<String>> = dismissed.asStateFlow()

    fun card(scope: CoroutineScope): StateFlow<WatchSetupCard?> =
        combine(watches, status, dismissed, connected) { w, s, d, c -> WatchSetupRules.card(w, s, d, c) }
            .stateIn(scope, SharingStarted.Eagerly, WatchSetupRules.card(watches.value, status.value, dismissed.value, connected.value))

    /**
     * "Not now" (or "Remove"): this watch is not offered again, nor set up
     * automatically; a different watch is.
     */
    fun notNow(nodeId: String) {
        dismissals.dismiss(nodeId)
        dismissed.value = dismissals.dismissed()
    }

    /** "Set up": pairs this watch. */
    suspend fun setUp(nodeId: String) = pair(nodeId)
}

/** Whether a connected watch with Aria is set up without a tap. On unless the user turns it off. */
interface WatchAutoSetupSetting {
    val enabled: StateFlow<Boolean>

    fun set(enabled: Boolean)
}

/**
 * "Set up watches automatically": when the watches with Aria change, sets up the
 * first one [WatchSetupRules.autoSetup] picks, then posts "Aria is set up on <watch>".
 * Each watch is tried once per run, so a failure does not retry in a loop.
 */
class WatchAutoSetup(
    private val setting: WatchAutoSetupSetting,
    private val signedIn: () -> Boolean,
    private val unlocked: () -> Boolean,
    private val dismissed: () -> Set<String>,
    private val status: () -> WatchPairingStatus,
    /** Pairs the watch with this node id and returns how it ended. */
    private val pair: suspend (nodeId: String) -> WatchPairingStatus,
    /** "Aria is set up on <watch>". */
    private val notifyPaired: (WatchNode) -> Unit,
) {
    private val lock = Mutex()
    private val attempted = mutableSetOf<String>()

    /** Returns the watch it set up, or null. */
    suspend fun onWatches(watches: List<WatchNode>): WatchNode? = lock.withLock {
        val watch = WatchSetupRules.autoSetup(
            watches = watches,
            status = status(),
            enabled = setting.enabled.value,
            signedIn = signedIn(),
            unlocked = unlocked(),
            dismissed = dismissed(),
            attempted = attempted,
        ) ?: return null
        attempted += watch.id
        val result = pair(watch.id)
        if (result !is WatchPairingStatus.Paired) return null
        notifyPaired(watch)
        watch
    }
}
