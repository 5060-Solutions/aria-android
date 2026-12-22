package com.solutions5060.aria.service

import android.net.Uri
import android.os.Build
import android.os.OutcomeReceiver
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log
import androidx.annotation.RequiresApi
import com.solutions5060.aria.call.AudioRouteOption
import com.solutions5060.aria.call.AudioRoutes
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.call.CallerIdNames
import com.solutions5060.aria.call.IncomingCaller

/**
 * Android Telecom ConnectionService for managing VoIP calls.
 *
 * The account is self-managed: Telecom arbitrates audio and interaction with
 * other calls, and Aria draws its own UI. Call logic lives in [CallManager];
 * this class only creates connections and hands them over.
 */
class AriaConnectionService : ConnectionService() {

    companion object {
        private const val TAG = "AriaConnectionService"
    }

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        Log.i(TAG, "Creating outgoing connection")
        val connection = AriaConnection().apply {
            setAddress(request?.address, TelecomManager.PRESENTATION_ALLOWED)
            val dialed = request?.address?.schemeSpecificPart
            val route = request?.extras?.getString(CallManager.EXTRA_LINE)
            setCallerDisplayName(
                dialed?.let { CallerIdNames.nameFor(this@AriaConnectionService, it, route) }
                    ?: dialed?.substringBefore("@") ?: "Unknown",
                TelecomManager.PRESENTATION_ALLOWED
            )
        }
        CallManager.onOutgoingConnectionCreated(connection, request?.extras?.getString(CallManager.EXTRA_RECORD_KEY))
        return connection
    }

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val extras = request?.extras
        val callerUri = extras?.getString(CallManager.EXTRA_CALLER_URI) ?: "Unknown"
        val callerName = extras?.getString(CallManager.EXTRA_CALLER_NAME)
        Log.i(TAG, "Creating incoming connection")

        val connection = AriaConnection().apply {
            val caller = IncomingCaller(callerUri, callerName)
            setAddress(
                Uri.fromParts("sip", callerUri.removePrefix("sip:"), null),
                if (caller.number == null) TelecomManager.PRESENTATION_RESTRICTED else TelecomManager.PRESENTATION_ALLOWED,
            )
            // The originate ring is the PBX placing the user's own call: never a colleague's name.
            val originate = extras?.getString(CallManager.EXTRA_ORIGINATE_TO) != null
            val route = extras?.getString(CallManager.EXTRA_LINE)
            val label = IncomingCaller.receiving(PhoneLines.accounts.value.incomingLabel(route))
            val name = if (originate) null else caller.number?.let {
                CallerIdNames.nameFor(this@AriaConnectionService, it, route)
            }
            val person = caller.title(name)
            setCallerDisplayName(
                listOfNotNull(person, label).joinToString(" · "),
                TelecomManager.PRESENTATION_ALLOWED
            )
        }
        if (!CallManager.onIncomingConnectionCreated(connection, extras)) {
            return Connection.createFailedConnection(DisconnectCause(DisconnectCause.BUSY))
        }
        return connection
    }

    override fun onCreateOutgoingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        Log.e(TAG, "Failed to create outgoing connection")
        CallManager.onOutgoingConnectionFailed(request?.extras?.getString(CallManager.EXTRA_RECORD_KEY))
    }

    override fun onCreateIncomingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        Log.e(TAG, "Failed to create incoming connection")
        CallManager.onIncomingConnectionFailed(request?.extras)
    }
}

/**
 * Represents a single VoIP call connection. Telecom-originated actions (a
 * Bluetooth headset button, a wearable, the system ending the call) are
 * forwarded to [CallManager], which drives the engine and reports state back.
 */
class AriaConnection : Connection() {

    companion object {
        private const val TAG = "AriaConnection"
    }

    /** API 34+: the endpoints Telecom last offered, to resolve a picked route. */
    private var endpoints: List<CallEndpoint> = emptyList()
    private var currentEndpoint: CallEndpoint? = null

    init {
        connectionProperties = PROPERTY_SELF_MANAGED
        connectionCapabilities = CAPABILITY_HOLD or CAPABILITY_SUPPORT_HOLD or CAPABILITY_MUTE
        // VoIP audio: Telecom puts the device in MODE_IN_COMMUNICATION.
        audioModeIsVoip = true
    }

    override fun onShowIncomingCallUi() {
        CallManager.onShowIncomingCallUi(this)
    }

    // Each action acts on this connection's own call, which with call waiting
    // need not be the one on screen.

    override fun onAnswer() {
        CallManager.answer(this)
    }

    override fun onAnswer(videoState: Int) {
        CallManager.answer(this)
    }

    override fun onReject() {
        CallManager.reject(this)
    }

    override fun onDisconnect() {
        CallManager.hangup(this)
    }

    override fun onAbort() {
        CallManager.hangup(this)
    }

    override fun onHold() {
        CallManager.setHold(this, true)
    }

    override fun onUnhold() {
        // Resuming holds the other call, if any (the core keeps one off hold).
        CallManager.setHold(this, false)
    }

    override fun onPlayDtmfTone(c: Char) {
        CallManager.sendDtmf(this, c.toString())
    }

    // ── Audio routing ──────────────────────────────────────────────────
    //
    // Telecom owns routing for a self-managed call; the app only asks. API 34
    // replaced CallAudioState/setAudioRoute with call endpoints, so both
    // models are handled and reported to the UI as AudioRouteState.

    @Deprecated("Superseded by call endpoints on API 34+")
    override fun onCallAudioStateChanged(state: CallAudioState) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        CallManager.onAudioRoutesChanged(this, AudioRoutes.fromRouteMask(state.supportedRouteMask, state.route))
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        endpoints = availableEndpoints
        reportEndpoints()
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        currentEndpoint = callEndpoint
        reportEndpoints()
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun reportEndpoints() {
        val described = endpoints.map { Triple(it.identifier.toString(), it.endpointType, it.endpointName) }
        CallManager.onAudioRoutesChanged(
            this,
            AudioRoutes.fromEndpoints(described, currentEndpoint?.identifier?.toString()),
        )
    }

    /** Asks Telecom to move the call's audio to [option]. */
    fun requestRoute(option: AudioRouteOption) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val endpoint = endpoints.firstOrNull { it.identifier.toString() == option.id } ?: return
            requestCallEndpointChange(
                endpoint,
                // The receiver only logs, so run it on Telecom's binder thread.
                { it.run() },
                object : OutcomeReceiver<Void, CallEndpointException> {
                    override fun onResult(result: Void?) {}
                    override fun onError(error: CallEndpointException) {
                        Log.w(TAG, "Endpoint change to ${option.label} failed: ${error.code}")
                    }
                },
            )
        } else {
            val route = AudioRoutes.routeForId(option.id) ?: return
            @Suppress("DEPRECATION")
            setAudioRoute(route)
        }
    }
}

/**
 * Global holder for the SIP engine instance.
 */
object SipEngineHolder {
    @Volatile var engine: uniffi.aria_mobile.AriaMobileEngine? = null
    @Volatile var audioBridge: AudioBridge? = null

    /** One handset audio route even when several registrations are listening. */
    @Synchronized
    fun bridge(context: android.content.Context): AudioBridge =
        audioBridge ?: AudioBridge(context.applicationContext).also { audioBridge = it }
}
