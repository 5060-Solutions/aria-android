package com.solutions5060.aria.service

import com.solutions5060.aria.R
import com.solutions5060.aria.Txt
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.solutions5060.aria.AppScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** What the status chip shows. Always shown with a text label, never color alone. */
enum class ConnectionStatus { SIGNED_OUT, OFFLINE, CONNECTING, REGISTERED, ERROR }

data class ConnectionState(
    val status: ConnectionStatus = ConnectionStatus.CONNECTING,
    /** Why the last attempt failed, for the connection sheet. */
    val error: String? = null,
    /** Whether Android reports a default network. */
    val online: Boolean = true,
    val gatewayUrl: String? = null,
    val deviceId: String? = null,
    /** [SystemClock.elapsedRealtime] of the last successful registration. */
    val registeredAtElapsed: Long? = null,
    /** The core is recovering from a network change or a refused token; calls continue. */
    val recovering: Boolean = false,
    /** The gateway instance holding the registration (`current_gateway()`, "host:port"). */
    val gatewayNode: String? = null,
)

/** Everything that moves [ConnectionState]. */
sealed interface ConnectionEvent {
    data object Connecting : ConnectionEvent
    data class Registered(
        val gatewayUrl: String?,
        val deviceId: String?,
        val atElapsed: Long,
        val gatewayNode: String? = null,
    ) : ConnectionEvent
    data class Failed(val message: String) : ConnectionEvent
    data object NotProvisioned : ConnectionEvent
    data class Online(val online: Boolean) : ConnectionEvent
    /** The core's `on_registration_changed`; [gatewayNode] is `current_gateway()` when it fired. */
    data class CoreRegistration(
        val status: String,
        val error: String?,
        val deviceId: String? = null,
        val gatewayNode: String? = null,
    ) : ConnectionEvent
    data object SignedOut : ConnectionEvent
}

/** Pure state transitions, unit-tested. */
object ConnectionReducer {
    fun reduce(s: ConnectionState, e: ConnectionEvent): ConnectionState = when (e) {
        ConnectionEvent.Connecting ->
            if (s.online) s.copy(status = ConnectionStatus.CONNECTING, error = null, recovering = false) else s
        is ConnectionEvent.Registered -> s.copy(
            status = ConnectionStatus.REGISTERED, error = null, recovering = false,
            gatewayUrl = e.gatewayUrl ?: s.gatewayUrl, deviceId = e.deviceId ?: s.deviceId,
            registeredAtElapsed = e.atElapsed, gatewayNode = e.gatewayNode ?: s.gatewayNode,
        )
        is ConnectionEvent.Failed ->
            // Offline explains the failure better than its exception does.
            if (!s.online) s.copy(status = ConnectionStatus.OFFLINE, error = e.message, recovering = false)
            else s.copy(status = ConnectionStatus.ERROR, error = e.message, recovering = false)
        ConnectionEvent.NotProvisioned -> ConnectionState(status = ConnectionStatus.SIGNED_OUT, online = s.online)
        is ConnectionEvent.Online -> when {
            s.status == ConnectionStatus.SIGNED_OUT -> s.copy(online = e.online)
            !e.online -> s.copy(online = false, status = ConnectionStatus.OFFLINE)
            // Back online: a reconnect follows and reports the outcome.
            s.status == ConnectionStatus.OFFLINE -> s.copy(online = true, status = ConnectionStatus.CONNECTING)
            else -> s.copy(online = true)
        }
        is ConnectionEvent.CoreRegistration -> when (e.status) {
            // After register_device, a recovery, or a move to another gateway
            // instance: the device id may be new.
            "registered" -> s.copy(
                status = ConnectionStatus.REGISTERED, error = null, recovering = false,
                deviceId = e.deviceId?.ifBlank { null } ?: s.deviceId,
                gatewayNode = e.gatewayNode ?: s.gatewayNode,
            )
            // A network change is being recovered from; live calls continue.
            "recovering" -> s.copy(status = ConnectionStatus.CONNECTING, error = null, recovering = true)
            // on_auth_required has fired and a new token is on its way; the
            // core resumes by itself after set_gateway_token.
            "auth_required" -> s.copy(status = ConnectionStatus.CONNECTING, error = null, recovering = true)
            // Incoming calls may not arrive until the next network change.
            "failed" -> s.copy(
                status = if (s.online) ConnectionStatus.ERROR else ConnectionStatus.OFFLINE,
                error = e.error ?: Txt.get(R.string.conn_err_registration_failed, "Registration failed"),
                recovering = false,
            )
            "unregistered" -> s.copy(status = ConnectionStatus.OFFLINE, error = e.error, recovering = false)
            else -> s
        }
        ConnectionEvent.SignedOut -> ConnectionState(status = ConnectionStatus.SIGNED_OUT, online = s.online)
    }
}

/** Capped exponential backoff for rebuilding an engine that could not be built. */
object ConnectRetry {
    const val FIRST_MS = 5_000L
    const val MAX_MS = 300_000L

    /** The wait before retry number [attempt] (1 is the first retry). */
    fun delayMs(attempt: Int): Long {
        if (attempt < 1) return FIRST_MS
        val shift = (attempt - 1).coerceAtMost(16)
        return (FIRST_MS shl shift).coerceAtMost(MAX_MS)
    }
}

/**
 * The app's connection to the push gateway, for the status chip and the
 * connection sheet, and the one place that (re)builds the engine:
 *
 * - at launch and whenever the app returns to the foreground ([onForeground]),
 * - when the network comes back or changes ([onNetworkChanged]: the core is
 *   told, and an engine that could not be built offline is built now),
 * - when the user taps Reconnect ([reconnect]).
 *
 * Incoming calls do not depend on any of this: the gateway sends them as
 * high-priority FCM data messages, which AriaFirebaseMessagingService turns
 * into a Telecom call whatever this state says, building the engine itself
 * if needed. The app holds no long-lived socket to the gateway.
 */
object GatewayConnection {

    private const val TAG = "GatewayConnection"

    private val _state = MutableStateFlow(ConnectionState())
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val inFlight = AtomicBoolean(false)

    @Volatile
    private var retryJob: Job? = null

    @Volatile
    private var attempts = 0

    fun dispatch(event: ConnectionEvent) {
        val line = describe(event)
        DiagLog.log("gateway", line)
        _state.update { ConnectionReducer.reduce(it, event) }
    }

    /** A log line for [event]: states, hosts and error text only (no tokens). */
    private fun describe(event: ConnectionEvent): String = when (event) {
        ConnectionEvent.Connecting -> "connecting"
        is ConnectionEvent.Registered -> "registered" + (event.gatewayNode?.let { " via $it" } ?: "")
        is ConnectionEvent.Failed -> "failed: ${event.message}"
        ConnectionEvent.NotProvisioned -> "not signed in"
        is ConnectionEvent.Online -> if (event.online) "online" else "offline"
        is ConnectionEvent.CoreRegistration ->
            "core ${event.status}" + (event.gatewayNode?.let { " via $it" } ?: "") + (event.error?.let { ": $it" } ?: "")
        ConnectionEvent.SignedOut -> "signed out"
    }

    /**
     * Builds the engine from the saved account if there is none (or, with
     * [fresh], logs in again and replaces it), reporting the outcome. One
     * attempt at a time; a request while one runs is dropped. A running
     * engine reports its own recovery through `on_registration_changed`.
     */
    fun connect(context: Context, fresh: Boolean = false) {
        if (!inFlight.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        dispatch(ConnectionEvent.Connecting)
        AppScope.scope.launch {
            try {
                if (EngineManager.savedCredentials(appContext) == null) {
                    cancelRetry()
                    dispatch(ConnectionEvent.NotProvisioned)
                    return@launch
                }
                val engine = when {
                    fresh -> EngineManager.login(appContext)
                    else -> EngineManager.ensureEngine(appContext)
                }
                if (engine == null) {
                    dispatch(ConnectionEvent.Failed(Txt.get(R.string.conn_err_no_gateway_credentials, "No gateway credentials")))
                    scheduleRetry(appContext)
                } else {
                    cancelRetry()
                    dispatch(
                        ConnectionEvent.Registered(
                            gatewayUrl = EngineManager.gatewayUrl(appContext),
                            deviceId = EngineManager.deviceId(appContext),
                            atElapsed = SystemClock.elapsedRealtime(),
                        ),
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Connect failed: ${e.javaClass.simpleName}")
                dispatch(ConnectionEvent.Failed(e.message ?: e.javaClass.simpleName))
                scheduleRetry(appContext)
            } finally {
                inFlight.set(false)
            }
        }
    }

    /**
     * The engine could not be built (offline at launch, gateway down, login
     * refused): try again by itself, 5 s, 10 s, ... up to 5 min, until it is
     * built or the user signs out. Network changes and the foreground try
     * at once as well.
     */
    private fun scheduleRetry(context: Context) {
        retryJob?.cancel()
        val attempt = ++attempts
        val wait = ConnectRetry.delayMs(attempt)
        DiagLog.log("gateway", "retrying in ${wait / 1000}s (attempt $attempt)")
        retryJob = AppScope.scope.launch {
            delay(wait)
            if (SipEngineHolder.engine == null) connect(context)
        }
    }

    private fun cancelRetry() {
        retryJob?.cancel()
        retryJob = null
        attempts = 0
    }

    /** The user asked to reconnect: log in afresh and replace the engine. */
    fun reconnect(context: Context) = connect(context, fresh = true)

    /**
     * The app came to the foreground: build the engine if there is none,
     * otherwise tell the core, which checks the path (the network may have
     * changed while the app was in the background) and reports the outcome.
     */
    fun onForeground(context: Context) {
        PhoneLines.refresh()
        val engine = SipEngineHolder.engine
        DiagLog.log("gateway", "foreground, engine ${if (engine == null) "absent" else "present"}")
        if (engine == null) connect(context) else notifyCore(context, engine)
    }

    /** The default network changed (reported at once by [NetworkChangeDetector], the first change of a burst included). */
    fun onNetworkChanged(context: Context) {
        PhoneLines.refresh()
        val engine = SipEngineHolder.engine
        DiagLog.log("gateway", "network changed, engine ${if (engine == null) "absent" else "present"}")
        // Started offline, or the last attempt failed: try now.
        if (engine == null) connect(context) else notifyCore(context, engine)
    }

    /**
     * A burst of network events is over with nothing new after the change
     * already told: hand the core the DNS servers the network has now, which
     * Android may have reported only after that change.
     */
    fun onNetworkSettled(context: Context) {
        PhoneLines.engines().forEach { runCatching { DnsServers.apply(context, it) } }
        val engine = SipEngineHolder.engine ?: return
        try {
            DnsServers.apply(context, engine)
        } catch (e: Exception) {
            Log.w(TAG, "DNS servers not updated: ${e.javaClass.simpleName}")
        }
    }

    /**
     * `notify_network_change`: returns at once; live calls move their media
     * by themselves and are never ended by it; progress arrives as
     * `recovering`, then `registered`, `failed` or `auth_required`.
     */
    private fun notifyCore(context: Context, engine: uniffi.aria_mobile.AriaMobileEngine) {
        try {
            // SRV lookups go to the DNS servers of the network now in use.
            DnsServers.apply(context, engine)
            engine.notifyNetworkChange()
        } catch (e: Exception) {
            Log.w(TAG, "notifyNetworkChange failed: ${e.javaClass.simpleName}")
        }
    }

    fun onConnectivity(context: Context, online: Boolean) {
        dispatch(ConnectionEvent.Online(online))
        if (online) PhoneLines.retryOffline()
        if (online && SipEngineHolder.engine == null) connect(context)
    }

    /**
     * The core's `on_registration_changed`. Keeps the latest gateway device
     * id, and makes sure a refused token is being renewed.
     */
    fun onCoreRegistration(context: Context, deviceId: String, status: String, error: String?) {
        if (status == "registered") GatewayDeviceIds.of(context).onRegistered(deviceId)
        if (status == "auth_required") EngineManager.onAuthRequired(context)
        val node = if (status == "registered") {
            try {
                SipEngineHolder.engine?.currentGateway()
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        dispatch(ConnectionEvent.CoreRegistration(status, error, deviceId, node))
    }

    fun onSignedOut() {
        cancelRetry()
        dispatch(ConnectionEvent.SignedOut)
    }
}
