package com.solutions5060.aria.wear.account

import android.content.Context
import android.content.SharedPreferences
import com.solutions5060.aria.provisioning.DEFAULT_SIP_TRANSPORT
import com.solutions5060.aria.provisioning.defaultSipPort
import com.solutions5060.aria.security.SecurePrefs
import com.solutions5060.aria.service.EnginePrefs
import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.watch.WatchAccountPayload
import uniffi.aria_mobile.SipCredentials

/** A small key-value store, so the account logic runs in JVM tests without SharedPreferences. */
internal interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun getLong(key: String): Long?
    fun putLong(key: String, value: Long?)
    fun clear()
}

internal class SharedPrefsKeyValueStore(private val prefs: () -> SharedPreferences) : KeyValueStore {
    override fun getString(key: String): String? = prefs().getString(key, null)

    override fun putString(key: String, value: String?) {
        prefs().edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }

    override fun getLong(key: String): Long? = prefs().let { if (it.contains(key)) it.getLong(key, 0L) else null }

    override fun putLong(key: String, value: Long?) {
        prefs().edit().apply { if (value == null) remove(key) else putLong(key, value) }.apply()
    }

    override fun clear() {
        prefs().edit().clear().apply()
    }
}

/** What the PBX calls need from the watch's saved account. */
interface WatchSession {
    fun account(): WatchAccountPayload?
    fun jwt(): String?
    fun saveLogin(login: PbxApiClient.LoginResult)
    fun extensionId(): String?
    fun tenantId(): String?
}

/**
 * The account the phone handed over, under the phone's own key names: the SIP
 * password, the PBX session JWT, the gateway token and the push token in
 * [SecurePrefs]; everything else in `aria_prefs`.
 */
class WatchAccountStore internal constructor(
    private val plain: KeyValueStore,
    private val secure: KeyValueStore,
) : WatchSession {

    constructor(context: Context) : this(
        SharedPrefsKeyValueStore {
            context.applicationContext.getSharedPreferences(EnginePrefs.NAME, Context.MODE_PRIVATE)
        },
        SharedPrefsKeyValueStore { SecurePrefs.get(context) },
    )

    private fun plainString(key: String): String? = plain.getString(key)?.ifEmpty { null }

    private fun secureString(key: String): String? = secure.getString(key)?.ifEmpty { null }

    fun save(payload: WatchAccountPayload) {
        plain.putString(KEY_API_URL, payload.apiUrl)
        plain.putString(KEY_TENANT_DOMAIN, payload.tenantDomain)
        plain.putString(KEY_USERNAME, payload.extension)
        plain.putString(KEY_DOMAIN, payload.sipDomain)
        plain.putString(KEY_REGISTRAR, payload.sipRegistrar)
        plain.putString(KEY_TRANSPORT, payload.sipTransport)
        plain.putString(KEY_PORT, payload.sipPort.toString())
        plain.putString(KEY_DISPLAY_NAME, payload.displayName)
        plain.putString(KEY_GATEWAY_URL, payload.gatewayUrl)
        plain.putString(KEY_VOICEMAIL_ACCESS, payload.voicemailAccess)
        plain.putLong(KEY_HELD_GENERATION, payload.generation)
        needsPairing = false
        secure.putString(KEY_SIP_PASSWORD, payload.sipPassword)
    }

    /** The generation of the account held, or null when none. */
    var heldGeneration: Long?
        get() = plain.getLong(KEY_HELD_GENERATION)
        set(value) = plain.putLong(KEY_HELD_GENERATION, value)

    /** The newest generation the phone told this watch to forget; survives [wipe]. */
    var lastUnpairedGeneration: Long
        get() = plain.getLong(KEY_LAST_UNPAIRED) ?: 0L
        set(value) = plain.putLong(KEY_LAST_UNPAIRED, value)

    var pbxDeviceId: String?
        get() = plainString(KEY_DEVICE_ID)
        set(value) = plain.putString(KEY_DEVICE_ID, value)

    /** The PBX refused this account (or no longer knows the device): set up again from the phone. Cleared by [save] and [wipe]. */
    var needsPairing: Boolean
        get() = plain.getString(KEY_NEEDS_PAIRING) == "1"
        set(value) = plain.putString(KEY_NEEDS_PAIRING, if (value) "1" else null)

    var gatewayToken: String?
        get() = secureString(KEY_GATEWAY_TOKEN)
        set(value) = secure.putString(KEY_GATEWAY_TOKEN, value)

    var gatewayUrl: String?
        get() = plainString(KEY_GATEWAY_URL)
        set(value) = plain.putString(KEY_GATEWAY_URL, value)

    var pushToken: String?
        get() = secureString(KEY_FCM_TOKEN)
        set(value) = secure.putString(KEY_FCM_TOKEN, value)

    /** Only the real gateway id, never the PBX id used as a fallback for older clients. */
    val gatewayDeviceId: String? get() = plainString(GatewayDeviceIds.KEY_GATEWAY)

    /** A registration without FCM, or a token change that has not reached both servers yet. */
    var pushSyncPending: Boolean
        get() = plain.getString(KEY_PUSH_PENDING) == "1"
        set(value) = plain.putString(KEY_PUSH_PENDING, if (value) "1" else null)

    /** The transport and port the PBX reported at registration. */
    fun saveTransport(transport: String, port: Int) {
        plain.putString(KEY_TRANSPORT, transport)
        plain.putString(KEY_PORT, port.toString())
    }

    override fun account(): WatchAccountPayload? {
        val apiUrl = plainString(KEY_API_URL) ?: return null
        val extension = plainString(KEY_USERNAME) ?: return null
        val sipDomain = plainString(KEY_DOMAIN) ?: return null
        val password = secureString(KEY_SIP_PASSWORD) ?: return null
        val transport = plainString(KEY_TRANSPORT) ?: DEFAULT_SIP_TRANSPORT
        return WatchAccountPayload(
            version = WatchAccountPayload.VERSION,
            generation = heldGeneration ?: 0L,
            apiUrl = apiUrl,
            tenantDomain = plainString(KEY_TENANT_DOMAIN).orEmpty(),
            extension = extension,
            sipPassword = password,
            sipDomain = sipDomain,
            sipRegistrar = plainString(KEY_REGISTRAR),
            sipTransport = transport,
            sipPort = plainString(KEY_PORT)?.toIntOrNull() ?: defaultSipPort(transport),
            displayName = plainString(KEY_DISPLAY_NAME).orEmpty(),
            gatewayUrl = plainString(KEY_GATEWAY_URL),
            voicemailAccess = plainString(KEY_VOICEMAIL_ACCESS),
        )
    }

    fun sipCredentials(): SipCredentials? {
        val account = account() ?: return null
        return SipCredentials(
            username = account.extension,
            password = account.sipPassword,
            domain = account.sipDomain,
            registrar = account.sipRegistrar,
            transport = account.sipTransport,
            port = account.sipPort.toUShort(),
            authUsername = null,
            displayName = account.displayName,
        )
    }

    override fun jwt(): String? = secureString(KEY_JWT)

    override fun saveLogin(login: PbxApiClient.LoginResult) {
        secure.putString(KEY_JWT, login.jwt)
        plain.putString(KEY_EXTENSION_ID, login.extensionId)
        plain.putString(KEY_TENANT_ID, login.tenantId)
    }

    override fun extensionId(): String? = plainString(KEY_EXTENSION_ID)

    override fun tenantId(): String? = plainString(KEY_TENANT_ID)

    /** Forgets the account and every credential; keeps only [lastUnpairedGeneration]. */
    fun wipe() {
        val lastUnpaired = lastUnpairedGeneration
        plain.clear()
        secure.clear()
        lastUnpairedGeneration = lastUnpaired
    }

    private companion object {
        // The phone's key names (EngineManager), so shared helpers read them unchanged.
        const val KEY_API_URL = "api_url"
        const val KEY_TENANT_DOMAIN = "tenant_domain"
        const val KEY_USERNAME = "sip_username"
        const val KEY_DOMAIN = "sip_domain"
        const val KEY_REGISTRAR = "sip_registrar"
        const val KEY_TRANSPORT = "sip_transport"
        const val KEY_PORT = "sip_port"
        const val KEY_DISPLAY_NAME = "sip_display_name"
        const val KEY_GATEWAY_URL = "gateway_url"
        const val KEY_VOICEMAIL_ACCESS = "voicemail_access"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_EXTENSION_ID = "extension_id"
        const val KEY_TENANT_ID = "tenant_id"
        const val KEY_SIP_PASSWORD = "sip_password"
        const val KEY_JWT = "jwt"
        const val KEY_GATEWAY_TOKEN = "gateway_token"
        const val KEY_FCM_TOKEN = "fcm_token"

        // Watch-only keys.
        const val KEY_PUSH_PENDING = "watch_push_pending"
        const val KEY_HELD_GENERATION = "watch_held_generation"
        const val KEY_NEEDS_PAIRING = "watch_needs_pairing"
        const val KEY_LAST_UNPAIRED = "watch_last_unpaired_generation"
    }
}
