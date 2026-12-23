package com.solutions5060.aria.wear.service

import android.content.Context
import android.util.Log
import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.service.AudioBridge
import com.solutions5060.aria.service.DeviceIdentity
import com.solutions5060.aria.service.DnsServers
import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.service.GatewayTokenRenewal
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.WatchScope
import com.solutions5060.aria.wear.account.NeedsPairingException
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchGateway
import com.solutions5060.aria.wear.account.WatchPbxAuth
import com.solutions5060.aria.wear.account.WearPlatform
import com.solutions5060.aria.wear.call.WatchCallManager
import com.solutions5060.aria.wear.status.WatchStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import uniffi.aria_mobile.AriaMobileEngine
import uniffi.aria_mobile.AudioCodec
import uniffi.aria_mobile.DeviceRegistration
import uniffi.aria_mobile.GatewayConfig
import uniffi.aria_mobile.MobileEventHandler
import uniffi.aria_mobile.MobileException
import uniffi.aria_mobile.SipCredentials

/**
 * The watch's SIP engine, built lazily from the saved account (never at app
 * launch) and only for the gateway's call-control and registration calls: no
 * event socket, no `ai*` methods. It mirrors the phone's
 * `EngineManager.startEngine` with the same `:engine` building blocks.
 * Blocks on the network: never call it on the main thread.
 */
object WatchEngine {
    private const val TAG = "WatchEngine"

    /** The fixed codec order on the watch. */
    internal val CODECS = listOf(AudioCodec.OPUS, AudioCodec.PCMU, AudioCodec.PCMA)

    private var registrations: WatchGatewayRegistrations? = null

    @Volatile
    private var engine: AriaMobileEngine? = null

    @Volatile
    private var audioBridge: AudioBridge? = null

    @Volatile
    private var renewal: GatewayTokenRenewal? = null

    /** The running engine, or one built from the stored gateway token; null when unpaired or never registered. */
    @Synchronized
    fun ensureEngine(context: Context): AriaMobileEngine? {
        engine?.let { return it }
        val appContext = context.applicationContext
        val store = WatchAccountStore(appContext)
        val credentials = store.sipCredentials() ?: return null
        val token = store.gatewayToken ?: return null
        // An authenticated watch can place calls before Firebase gives it a delivery token.
        val pushToken = store.pushToken.orEmpty()
        return try {
            start(appContext, store.gatewayUrl ?: WearPlatform.DEFAULT_GATEWAY_URL, token, credentials, pushToken).first
        } catch (e: Exception) {
            Log.w(TAG, "Engine not started: ${e.javaClass.simpleName}")
            null
        }
    }

    /** The PBX has accepted the saved token. A cold start includes it in the registration. */
    @Synchronized
    internal fun updatePush(context: Context, token: String): Boolean {
        val running = engine ?: return ensureEngine(context) != null
        return withAuthRetry(context) { GatewayDeviceIds.of(context).updatePushToken(running, token) }
    }

    /** Registers through a fresh engine, which then stays as the running one. */
    fun gateway(context: Context): WatchGateway = object : WatchGateway {
        override fun register(
            gatewayUrl: String,
            gatewayToken: String,
            credentials: SipCredentials,
            pushToken: String,
        ): String = synchronized(WatchEngine) {
            reset()
            start(context.applicationContext, gatewayUrl, gatewayToken, credentials, pushToken).second
        }
    }

    /** Runs an engine call, renewing the gateway token and retrying once on a rejection. Blocks. */
    fun <T> withAuthRetry(context: Context, call: () -> T): T = tokenRenewal(context).retryOnAuthFailure(call)

    /** A call is starting: the next media callback may open the microphone and speaker. */
    fun beginCallAudio() {
        audioBridge?.beginCall()
    }

    /** The call is over: close the microphone and speaker. */
    fun endCallAudio() {
        audioBridge?.stop()
    }

    /** The gateway rejected the token outside a request we can retry: renew it in the background. */
    fun renewTokenInBackground(context: Context) {
        val appContext = context.applicationContext
        WatchScope.scope.launch(Dispatchers.IO) {
            try {
                val tokens = tokenRenewal(appContext)
                tokens.renew(tokens.generation)
            } catch (e: Exception) {
                Log.w(TAG, "Token renewal failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Drops the running engine. */
    @Synchronized
    fun reset() {
        registrations?.stop()
        registrations = null
        audioBridge?.stop()
        engine = null
        audioBridge = null
        renewal = null
    }

    /** The running engine without building one (sign-out, token updates). */
    fun current(): AriaMobileEngine? = engine

    internal fun registration(
        credentials: SipCredentials,
        pushToken: String,
        identity: DeviceIdentity,
    ) = DeviceRegistration(
        platform = WearPlatform.PLATFORM,
        pushToken = pushToken,
        bundleId = WearPlatform.BUNDLE_ID,
        sip = credentials,
        // The watch places a call itself when the user starts one from another device.
        originate = true,
        deviceModel = identity.model,
        appVersion = identity.appVersion,
    )

    private fun start(
        context: Context,
        gatewayUrl: String,
        gatewayToken: String,
        credentials: SipCredentials,
        pushToken: String,
    ): Pair<AriaMobileEngine, String> {
        val newEngine = AriaMobileEngine(GatewayConfig(baseUrl = gatewayUrl, apiKey = gatewayToken))
        DnsServers.apply(context, newEngine)
        val bridge = AudioBridge(context)
        newEngine.setAudioBridge(bridge)
        val registrations = WatchGatewayRegistrations(GatewayDeviceIds.of(context))
        val calls = WatchCallManager.eventHandler
        newEngine.setEventHandler(object : MobileEventHandler by calls {
            override fun onRegistrationChanged(deviceId: String, status: String, error: String?) {
                registrations.changed(deviceId, status)
                calls.onRegistrationChanged(deviceId, status, error)
            }
        })
        newEngine.setCodecPreferences(CODECS)
        val tokens = tokenRenewal(context)
        val seen = tokens.generation
        val identity = DeviceIdentity.current(context)
        val response = try {
            try {
                newEngine.registerDevice(registration(credentials, pushToken, identity))
            } catch (e: MobileException.AuthenticationException) {
                // The token has expired; this engine is not installed yet, so hand it the new one directly.
                val fresh = tokens.renewBlocking(seen) ?: throw e
                newEngine.setGatewayToken(fresh)
                newEngine.registerDevice(registration(credentials, pushToken, identity))
            }.also { check(it.deviceId.isNotBlank()) { "No gateway device id" } }
        } catch (e: Exception) {
            // Never installed: release it instead of dropping it.
            bridge.stop()
            runCatching { newEngine.close() }.exceptionOrNull()?.let {
                Log.w(TAG, "Engine close failed: ${it.javaClass.simpleName}")
            }
            throw e
        }
        registrations.start(response.deviceId)
        this.registrations = registrations
        engine = newEngine
        audioBridge = bridge
        WatchStatus.refresh(context)
        return newEngine to response.deviceId
    }

    @Synchronized
    private fun tokenRenewal(context: Context): GatewayTokenRenewal {
        renewal?.let { return it }
        val appContext = context.applicationContext
        val store = WatchAccountStore(appContext)
        return GatewayTokenRenewal(
            WatchRenewalPbx(
                store,
                client = { PbxApiClient(store.account()?.apiUrl ?: throw NeedsPairingException("No account")) },
                onNeedsPairing = { WatchStatus.markNeedsPairing(appContext) },
            ),
            install = { token ->
                store.gatewayToken = token
                try {
                    engine?.setGatewayToken(token)
                } catch (e: Exception) {
                    Log.w(TAG, "setGatewayToken failed: ${e.javaClass.simpleName}")
                }
            },
        ).also { renewal = it }
    }
}

/**
 * The delivery token can change the gateway id (and SIP instance) without changing the PBX device.
 * Each engine owns its callbacks. A retired engine cannot write its old id over the next account.
 */
internal class WatchGatewayRegistrations(private val ids: GatewayDeviceIds) {
    private var active = false

    @Synchronized
    fun start(deviceId: String) {
        ids.onRegistered(deviceId)
        active = true
    }

    @Synchronized
    fun changed(deviceId: String, status: String) {
        if (active && status == "registered") ids.onRegistered(deviceId)
    }

    @Synchronized
    fun stop() {
        active = false
        ids.clear()
    }
}

/**
 * The PBX calls gateway-token renewal needs, over the watch's own account.
 * Unlike the phone, the watch never registers a new device when the PBX no
 * longer knows its own (404): that would resurrect a watch the phone removed
 * while it was off. It is marked as needing to be set up again instead.
 */
internal class WatchRenewalPbx(
    private val store: WatchAccountStore,
    private val client: () -> PbxApiClient,
    private val onNeedsPairing: () -> Unit,
) : GatewayTokenRenewal.Pbx {
    private val auth: PbxAuth = WatchPbxAuth(store, client, onNeedsPairing)

    override fun sessionJwt(): String? = store.jwt()

    override fun deviceId(): String? = store.pbxDeviceId

    override fun requestGatewayToken(jwt: String, deviceId: String): String =
        client().renewGatewayToken(jwt, deviceId)

    override fun login(): String = auth.relogin()

    override fun registerDevice(jwt: String): GatewayTokenRenewal.Registration {
        store.needsPairing = true
        onNeedsPairing()
        throw NeedsPairingException("The PBX no longer knows this watch")
    }
}
