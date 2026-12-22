package com.solutions5060.aria.service

import android.content.Context
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.call.CodecPreferences
import com.solutions5060.aria.pbx.AccountId
import com.solutions5060.aria.pbx.DeviceRemovals
import com.solutions5060.aria.pbx.PendingRemoval
import com.solutions5060.aria.pbx.PrefsPendingRemovalStore
import com.solutions5060.aria.pbx.of
import com.solutions5060.aria.provisioning.defaultSipPort
import com.solutions5060.aria.security.SecurePrefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uniffi.aria_mobile.AriaMobileEngine
import uniffi.aria_mobile.GatewayConfig
import uniffi.aria_mobile.MobileEventHandler

/**
 * One PBX login, renewable gateway session and independent SIP registration per line.
 * Blocking operations serialize on this line only. The registry never waits for the network.
 */
internal class AdditionalLine(
    private val context: Context,
    initial: LineCredentials,
    private val changed: (AdditionalLine) -> Unit,
) : GatewayTokenRenewal.Pbx {
    private val client = PbxApiClient(initial.config.apiUrl)
    private val recordLock = Any()
    @Volatile var saved = initial
        private set
    @Volatile var engine: AriaMobileEngine? = null
        private set
    @Volatile var status = LineStatus.CONNECTING
        private set
    @Volatile var removed = false
        private set
    private var retry: Job? = null
    private var attempts = 0
    private var pushInUse = ""

    private fun update(transform: (LineCredentials) -> LineCredentials) {
        synchronized(recordLock) { saved = transform(saved) }
        changed(this)
    }

    val renewal = GatewayTokenRenewal(this, install = { token ->
        if (!removed) {
            update { it.copy(token = token) }
            engine?.setGatewayToken(token)
        }
    }, log = { /* A PBX error can contain details of another account. */ })

    override fun sessionJwt() = saved.jwt
    override fun deviceId() = saved.deviceId
    override fun requestGatewayToken(jwt: String, deviceId: String) = client.renewGatewayToken(jwt, deviceId)

    private fun signIn(): String {
        val config = saved.config
        val login = client.extensionLogin(config.username, config.password, config.tenantDomain)
        check(lineUUID(login.extensionId) == saved.id && login.tenantId == saved.tenantId)
        return login.jwt
    }

    /** Read account capabilities without borrowing credentials from the primary line. */
    fun profile(): String {
        check(!removed)
        return try {
            client.me(saved.jwt)
        } catch (e: PbxApiClient.HttpException) {
            if (e.code != 401) throw e
            client.me(login())
        }
    }

    override fun login(): String {
        check(!removed)
        return signIn().also { jwt -> update { it.copy(jwt = jwt) } }
    }

    override fun registerDevice(jwt: String): GatewayTokenRenewal.Registration {
        check(!removed)
        val push = EngineManager.knownPushToken(context).ifBlank { saved.push }
        check(push.isNotBlank())
        val identity = DeviceIdentity.current(context)
        val device = try {
            client.registerDevice(jwt, push, "android", identity.model, identity.appVersion, additionalLine = true)
        } catch (e: PbxApiClient.HttpException) {
            val id = e.deviceId
            if (id.isNullOrBlank() || e.code !in 502..503) throw e
            update { it.copy(deviceId = id, push = push) }
            return GatewayTokenRenewal.Registration(id, null)
        }
        val gateway = device.gatewayUrl.ifBlank { EngineManager.DEFAULT_GATEWAY_URL }
        update {
            val transport = device.sipTransport
            val config = if (transport == null) it.config else it.config.copy(
                transport = transport,
                port = device.sipPort ?: defaultSipPort(transport),
            )
            it.copy(deviceId = device.deviceId, gateway = gateway, config = config, push = push)
        }
        PrefsPendingRemovalStore { SecurePrefs.removals(context) }.clear(device.deviceId)
        return GatewayTokenRenewal.Registration(device.deviceId, device.gatewayToken.takeIf { it.isNotEmpty() })
    }

    private fun registerPbx() {
        val result = registerDevice(saved.jwt)
        val token = result.gatewayToken ?: requestGatewayToken(saved.jwt, result.deviceId)
        update { it.copy(token = token, restoring = false) }
        engine?.setGatewayToken(token)
    }

    private fun rotate(push: String) {
        try {
            try {
                client.updatePushToken(saved.jwt, saved.deviceId, push)
            } catch (e: PbxApiClient.HttpException) {
                if (e.code != 401) throw e
                client.updatePushToken(login(), saved.deviceId, push)
            }
            update { it.copy(push = push) }
        } catch (e: PbxApiClient.HttpException) {
            if (e.code != 404) throw e
            login()
            registerPbx()
        }
    }

    private val events = object : MobileEventHandler by CallManager.eventHandler {
        override fun onRegistrationChanged(deviceId: String, status: String, error: String?) {
            if (removed) return
            when (status) {
                "registered" -> {
                    if (deviceId.isNotBlank() && saved.gatewayDeviceId != deviceId) {
                        update { it.copy(gatewayDeviceId = deviceId) }
                    }
                    setStatus(LineStatus.CONNECTED)
                }
                "recovering", "auth_required" -> setStatus(LineStatus.CONNECTING)
                else -> {
                    setStatus(LineStatus.OFFLINE)
                    AppScope.scope.launch { scheduleRetry() }
                }
            }
        }

        override fun onAuthRequired() = renew()
    }

    fun renew() {
        val seen = renewal.generation
        AppScope.scope.launch {
            if (!removed && renewal.renew(seen) == null) {
                setStatus(LineStatus.OFFLINE)
                scheduleRetry()
            }
        }
    }

    private fun setStatus(value: LineStatus) {
        status = value
        changed(this)
    }

    private fun makeEngine(): AriaMobileEngine {
        val url = callingGateway(saved.gateway)
        return AriaMobileEngine(GatewayConfig(url, saved.token)).also {
            DnsServers.apply(context, it)
            it.setAudioBridge(SipEngineHolder.bridge(context))
            it.setEventHandler(events)
            CodecPreferences.applyTo(it, CodecPreferences.load(context))
        }
    }

    /** Cold pushes, foreground reconnects and FCM token rotation all follow this path. */
    @Synchronized
    fun connect(refresh: Boolean = false): AriaMobileEngine {
        check(!removed)
        val push = EngineManager.knownPushToken(context).ifBlank { saved.push }
        check(push.isNotBlank())
        if (saved.restoring) {
            // A transferred account has no JWT or PBX device identity on this phone.
            // Retry from the saved SIP account even after a partial registration.
            login()
            registerPbx()
        } else if (saved.deviceId.isBlank()) {
            registerPbx()
        }
        // Still update the gateway if the PBX was temporarily unavailable, then repair the PBX.
        if (saved.push != push) {
            try {
                rotate(push)
            } catch (_: Exception) {
                // The unchanged PBX token below triggers another attempt.
            }
        }
        check(!removed)
        val running = engine
        if (running != null && status == LineStatus.CONNECTED && pushInUse == push) {
            if (refresh) {
                DnsServers.apply(context, running)
                running.notifyNetworkChange()
            }
            if (saved.push != push) scheduleRetry()
            return running
        }
        setStatus(LineStatus.CONNECTING)
        val current = running ?: makeEngine().also { engine = it }
        try {
            val registration = EngineManager.registration(
                saved.sip, push, DeviceIdentity.current(context), additionalLine = true,
            )
            val result = renewal.retryOnAuthFailure { current.registerDevice(registration) }
            pushInUse = push
            if (saved.gatewayDeviceId != result.deviceId) update { it.copy(gatewayDeviceId = result.deviceId) }
            setStatus(LineStatus.CONNECTED)
            attempts = 0
            if (saved.push != push) scheduleRetry()
            return current
        } catch (e: Exception) {
            setStatus(LineStatus.OFFLINE)
            throw e
        }
    }

    fun refresh() {
        AppScope.scope.launch {
            if (!removed) runCatching { connect(refresh = true) }.onFailure {
                setStatus(LineStatus.OFFLINE)
                scheduleRetry()
            }
        }
    }

    @Synchronized
    private fun scheduleRetry() {
        if (removed || retry?.isActive == true) return
        val wait = ConnectRetry.delayMs(++attempts)
        retry = AppScope.scope.launch {
            delay(wait)
            synchronized(this@AdditionalLine) { retry = null }
            if (status != LineStatus.CONNECTED || saved.push != EngineManager.knownPushToken(context)) refresh()
        }
    }

    fun retire(): Job {
        removed = true
        return AppScope.scope.launch { close() }
    }

    @Synchronized
    private fun close() {
        retry?.cancel()
        val record = saved
        val config = record.config
        if (record.gatewayDeviceId.isNotBlank()) {
            runCatching { engine?.unregisterDevice(record.gatewayDeviceId) }.getOrNull()
        }
        runCatching { engine?.close() }.getOrNull()
        engine = null
        if (record.deviceId.isNotBlank()) {
            val owner = AccountId.of(config.apiUrl, config.tenantDomain, config.username)
            DeviceRemovals.of(context).request(
                PendingRemoval(config.apiUrl, record.deviceId, record.jwt, owner), ::signIn,
            )
        }
    }
}
