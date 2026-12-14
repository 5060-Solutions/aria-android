package com.solutions5060.aria.watch

import org.json.JSONObject

/** Data Layer capabilities and paths shared by the phone and the watch. */
object WatchPaths {
    const val CAPABILITY_WATCH = "aria_wear_app"
    const val CAPABILITY_PHONE = "aria_phone_app"

    /** Message, phone to watch: a [WatchAccountPayload]. */
    const val PAIR = "/aria/pair"

    /** Message, watch to phone: a [WatchPairResult]. */
    const val PAIR_RESULT = "/aria/pair-result"

    /** Data item owned by the phone: a [WatchPairingState]. */
    const val PAIRING_STATE = "/aria/pairing"

    /** Message, watch to phone: a [WatchPairingState] with paired = false. */
    const val WATCH_SIGNED_OUT = "/aria/watch-signed-out"

    /** Message, watch to phone, empty: an unpaired watch asks the phone to offer setup. */
    const val SETUP_REQUEST = "/aria/setup-request"

    /** Message, phone to watch: a [WatchSetupAnswer] to [SETUP_REQUEST]. */
    const val SETUP_REQUEST_RESULT = "/aria/setup-request-result"

    /** Message, phone to watch: a [WatchCallTake]; the watch moves the phone's call to itself. */
    const val CALL_TAKE = "/aria/call/take"

    /** Message, watch to phone: a [WatchCallTakeResult] for [CALL_TAKE]. */
    const val CALL_TAKE_RESULT = "/aria/call/take-result"

    /** Data item owned by the phone: a [PhoneCallState], the call the phone has now (if any). */
    const val PHONE_CALL = "/aria/phone-call"

    /** Data item owned by the phone: [PhoneSettings] the watch follows (its app language). */
    const val PHONE_SETTINGS = "/aria/phone-settings"

    /** Data item owned by the phone: [PhoneRecentCalls], its History's incoming calls for the watch's Recents. */
    const val PHONE_RECENT_CALLS = "/aria/recent-calls"
}

/**
 * The phone's answer to a watch's setup request. The phone never pairs on a
 * request: it only offers setup, and the user taps on the phone.
 */
enum class WatchSetupAnswer(val wire: String) {
    /** The phone posted "Set up Aria on your watch?". */
    NOTIFIED("notified"),

    /** The phone could not ask (signed out, or notifications off): open Aria on the phone. */
    OPEN_PHONE("open_phone"),
    ;

    /** `{"answer":"<wire>"}` in UTF-8. */
    fun toBytes(): ByteArray = JSONObject().put("answer", wire).toString().toByteArray(Charsets.UTF_8)

    companion object {
        fun fromBytes(bytes: ByteArray): WatchSetupAnswer? = try {
            val wire = JSONObject(String(bytes, Charsets.UTF_8)).optString("answer")
            entries.firstOrNull { it.wire == wire }
        } catch (_: org.json.JSONException) {
            null
        }
    }
}

private fun JSONObject.optNonBlank(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

/** The account the phone hands to the watch. Carries the SIP password: never log it. */
data class WatchAccountPayload(
    val version: Int,
    val generation: Long,
    val apiUrl: String,
    val tenantDomain: String,
    val extension: String,
    val sipPassword: String,
    val sipDomain: String,
    val sipRegistrar: String?,
    val sipTransport: String,
    val sipPort: Int,
    val displayName: String,
    val gatewayUrl: String?,
    val voicemailAccess: String?,
) {
    /** UTF-8 JSON with snake_case keys. */
    fun toBytes(): ByteArray = JSONObject().apply {
        put("version", version)
        put("generation", generation)
        put("api_url", apiUrl)
        put("tenant_domain", tenantDomain)
        put("extension", extension)
        put("sip_password", sipPassword)
        put("sip_domain", sipDomain)
        put("sip_registrar", sipRegistrar ?: JSONObject.NULL)
        put("sip_transport", sipTransport)
        put("sip_port", sipPort)
        put("display_name", displayName)
        put("gateway_url", gatewayUrl ?: JSONObject.NULL)
        put("voicemail_access", voicemailAccess ?: JSONObject.NULL)
    }.toString().toByteArray(Charsets.UTF_8)

    override fun toString(): String =
        "WatchAccountPayload(version=$version, generation=$generation, extension=$extension, " +
            "sipDomain=$sipDomain, sipPassword=<redacted>)"

    /** Same account: apiUrl, tenantDomain, extension and sipDomain all equal. */
    fun sameAccountAs(other: WatchAccountPayload): Boolean =
        apiUrl == other.apiUrl &&
            tenantDomain == other.tenantDomain &&
            extension == other.extension &&
            sipDomain == other.sipDomain

    companion object {
        const val VERSION = 1

        fun fromBytes(bytes: ByteArray): WatchAccountPayload? = try {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            WatchAccountPayload(
                version = o.getInt("version"),
                generation = o.getLong("generation"),
                apiUrl = o.optNonBlank("api_url") ?: return null,
                tenantDomain = o.optNonBlank("tenant_domain").orEmpty(),
                extension = o.optNonBlank("extension") ?: return null,
                sipPassword = o.optNonBlank("sip_password") ?: return null,
                sipDomain = o.optNonBlank("sip_domain") ?: return null,
                sipRegistrar = o.optNonBlank("sip_registrar"),
                sipTransport = o.optNonBlank("sip_transport") ?: return null,
                sipPort = o.getInt("sip_port"),
                displayName = o.optNonBlank("display_name").orEmpty(),
                gatewayUrl = o.optNonBlank("gateway_url"),
                voicemailAccess = o.optNonBlank("voicemail_access"),
            )
        } catch (_: Exception) {
            null
        }
    }
}

enum class WatchPairError(val wire: String) {
    PLATFORM_UNSUPPORTED("platform_unsupported"),
    SIGN_IN_FAILED("sign_in_failed"),
    NETWORK("network"),
    PUSH_UNAVAILABLE("push_unavailable"),
    REJECTED("rejected"),
    ;

    companion object {
        fun fromWire(value: String?): WatchPairError? = entries.firstOrNull { it.wire == value }
    }
}

/** The watch's answer to a pair message. [deviceId] is set on success, [error] on failure. */
data class WatchPairResult(val generation: Long, val deviceId: String?, val error: WatchPairError?) {
    fun toBytes(): ByteArray = JSONObject().apply {
        put("generation", generation)
        put("device_id", deviceId ?: JSONObject.NULL)
        put("error", error?.wire ?: JSONObject.NULL)
    }.toString().toByteArray(Charsets.UTF_8)

    companion object {
        fun fromBytes(bytes: ByteArray): WatchPairResult? = try {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            WatchPairResult(
                generation = o.getLong("generation"),
                deviceId = o.optNonBlank("device_id"),
                error = WatchPairError.fromWire(o.optNonBlank("error")),
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** Whether the phone considers the watch paired, as of [generation]. */
data class WatchPairingState(val generation: Long, val paired: Boolean) {
    fun toBytes(): ByteArray = JSONObject().apply {
        put("generation", generation)
        put("paired", paired)
    }.toString().toByteArray(Charsets.UTF_8)

    companion object {
        fun fromBytes(bytes: ByteArray): WatchPairingState? = try {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            WatchPairingState(o.getLong("generation"), o.getBoolean("paired"))
        } catch (_: Exception) {
            null
        }
    }
}

object WatchPairingRules {
    /** The next generation: strictly increasing even after a phone reinstall. */
    fun nextGeneration(previous: Long, nowMillis: Long): Long = maxOf(previous + 1, nowMillis)

    /** The watch accepts a payload only of this version, newer than anything it was told to forget. */
    fun accept(payload: WatchAccountPayload, lastUnpairedGeneration: Long): Boolean =
        payload.version == WatchAccountPayload.VERSION && payload.generation > lastUnpairedGeneration

    /** The watch wipes for an unpaired state at or after the generation it holds (or when it holds none). */
    fun mustWipe(state: WatchPairingState, heldGeneration: Long?): Boolean =
        !state.paired && (heldGeneration == null || state.generation >= heldGeneration)

    /** A pair for another account replaces the held one only after a wipe. */
    fun needsWipeBefore(incoming: WatchAccountPayload, held: WatchAccountPayload?): Boolean =
        held != null && !incoming.sameAccountAs(held)
}
