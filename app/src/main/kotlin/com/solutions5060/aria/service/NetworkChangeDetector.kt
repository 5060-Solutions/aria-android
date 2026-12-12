package com.solutions5060.aria.service

/** The kinds of link a default network can run over. */
enum class NetTransport { WIFI, CELLULAR, ETHERNET, VPN, OTHER }

/**
 * Default-network events, free of android.net types so the rules in
 * [NetworkChangeDetector] are unit-tested. [ConnectivityNetworkSource]
 * translates ConnectivityManager's default-network callback into these.
 */
interface DefaultNetworkCallback {
    /** [network] became the default network (first connect, or a switch to it). */
    fun onAvailable(network: String)

    /** [network] went away; if it was the default, the device may be offline. */
    fun onLost(network: String)

    fun onCapabilitiesChanged(network: String, transports: Set<NetTransport>, validated: Boolean)

    /** [addresses] are the routable (non-link-local) addresses on [network]. */
    fun onLinkPropertiesChanged(network: String, addresses: Set<String>)
}

/** Delivers default-network events. One registration at a time. */
interface NetworkSource {
    fun register(callback: DefaultNetworkCallback)
    fun unregister()
}

/** Runs work later; returns a handle that cancels it. Injected so tests control time. */
fun interface Scheduler {
    fun schedule(delayMillis: Long, task: () -> Unit): Cancellable
}

fun interface Cancellable {
    fun cancel()
}

/**
 * Decides when the core must hear `notify_network_change`: on every change of
 * the default network that can break the gateway's view of this device —
 *
 * - a new default network (first connect, Wi-Fi to cellular or back, a VPN
 *   coming up), whatever the order Android reports the old one lost in;
 * - a change of address on the same network (DHCP renew, IPv6 renumbering,
 *   a roam between access points that changes the IP);
 * - a change of transport on the same network object, or the network
 *   becoming validated (a captive portal signed in to);
 * - losing the default network.
 *
 * The first change is reported at once (leading edge), so the core moves
 * live calls' media and the relay re-latches without waiting; the core
 * settles a burst itself and leaves a call alone whose path did not change.
 * Further changes in the same burst (Android often reports available,
 * capabilities and link properties within a few hundred ms) produce one more
 * notification [debounceMillis] after the last of them (trailing edge). A
 * burst with nothing after its first change ends with [onSettled] instead,
 * so what is only known once the burst is over (the DNS servers, which
 * arrive with the link properties) still reaches the core. Losing the
 * default network also reports [onConnectivity] false at once.
 */
class NetworkChangeDetector(
    private val scheduler: Scheduler,
    private val onChange: () -> Unit,
    private val onConnectivity: (online: Boolean) -> Unit = {},
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MS,
    /** Every change of what is known about the default network, for diagnostics. */
    private val onSnapshot: (NetworkSnapshot) -> Unit = {},
    /** A burst ended with no change after the one already reported. */
    private val onSettled: () -> Unit = {},
) : DefaultNetworkCallback {

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 500L
    }

    private var current: String? = null
    private var transports: Set<NetTransport>? = null
    private var validated: Boolean? = null
    private var addresses: Set<String>? = null
    private var pending: Cancellable? = null

    /** A change arrived after the leading notification of the burst in progress. */
    private var trailing = false

    /** The default network now, or null when offline. */
    val currentNetwork: String? get() = current

    @Synchronized
    override fun onAvailable(network: String) {
        if (network == current) return
        current = network
        transports = null
        validated = null
        addresses = null
        onConnectivity(true)
        changed()
    }

    @Synchronized
    override fun onLost(network: String) {
        // With a default-network callback the replacement may already have
        // been reported; only the loss of the current default matters.
        if (network != current) return
        current = null
        transports = null
        validated = null
        addresses = null
        onConnectivity(false)
        // The core is told about losses too (it marks the path down and
        // coalesces the burst); the next default network is another change.
        changed()
    }

    @Synchronized
    override fun onCapabilitiesChanged(network: String, transports: Set<NetTransport>, validated: Boolean) {
        if (network != current) return
        val before = this.transports
        val wasValidated = this.validated
        this.transports = transports
        this.validated = validated
        val transportChanged = before != null && before != transports
        val becameValidated = wasValidated == false && validated
        if (transportChanged || becameValidated) changed() else publish()
    }

    @Synchronized
    override fun onLinkPropertiesChanged(network: String, addresses: Set<String>) {
        if (network != current) return
        val before = this.addresses
        this.addresses = addresses
        if (before != null && before != addresses) changed()
    }

    private fun publish() = onSnapshot(
        NetworkSnapshot(online = current != null, transports = transports.orEmpty(), validated = validated),
    )

    private fun changed() {
        publish()
        val leading = pending == null
        pending?.cancel()
        if (!leading) trailing = true
        pending = scheduler.schedule(debounceMillis) {
            val again = synchronized(this) {
                pending = null
                trailing.also { trailing = false }
            }
            if (again) onChange() else onSettled()
        }
        if (leading) onChange()
    }
}
