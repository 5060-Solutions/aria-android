package com.solutions5060.aria.service

import com.solutions5060.aria.R
import com.solutions5060.aria.Txt
import com.solutions5060.aria.call.IncomingCaller
import com.solutions5060.aria.provisioning.ProvisioningCredentials
import com.solutions5060.aria.provisioning.validateProvisioning
import org.json.JSONArray
import org.json.JSONObject
import uniffi.aria_mobile.SipCredentials
import java.net.URI
import java.util.UUID

/** Exactly one account owns the existing signed-in services. Only the route for new calls changes. */
data class CallingAccount(
    val id: String,
    val name: String,
    val number: String,
    val domain: String,
    val primary: Boolean,
    val status: LineStatus = LineStatus.CONNECTING,
) {
    /** Null always means the original account. A missing additional account must never resolve to it. */
    val route: String? get() = if (primary) null else id
    val address: String get() = "$number@$domain"
    val title: String get() = name.takeIf { it.isNotBlank() && it != number } ?: number
}

enum class LineStatus { CONNECTING, CONNECTED, OFFLINE }

data class CallingAccounts(
    val lines: List<CallingAccount> = emptyList(),
    val outboundId: String? = null,
) {
    val multiple get() = lines.size > 1
    val outgoing get() = lines.firstOrNull { it.route == outboundId }
    fun label(route: String?): String? = if (multiple) lines.find { it.route == route }?.address else null

    /** Use the saved order to distinguish otherwise identical lines, regardless of the selected outbound line. */
    fun incomingLabel(route: String?): String? {
        if (!multiple) return null
        val index = lines.indexOfFirst { it.route == route }
        val line = lines.getOrNull(index) ?: return null
        val name = IncomingCaller(line.address, null).cleanName(line.name)
        if (name != null && lines.none { it.id != line.id && it.name.trim().equals(name, true) }) return name
        if (line.number.isNotBlank() && '@' !in line.number &&
            lines.none { it.id != line.id && it.number == line.number }
        ) return line.number
        return Txt.get(R.string.line_ordinal, "Line %1\$d", index + 1)
    }

    /** Use the extension shown in the dialer. Keep the account address for
     * outgoing calls only when different accounts share that extension. */
    fun outgoingLabel(route: String?): String? {
        if (!multiple) return null
        val line = lines.firstOrNull { it.route == route } ?: return null
        if (lines.any { it.id != line.id && it.number == line.number }) return line.address
        val name = incomingLabel(route)
        return if (name == null || name == line.number) line.number else "$name · " + line.number
    }

    /** A legacy push is unambiguous only while there is just one account on the phone. */
    fun recipient(id: String?): CallingAccount? {
        if (id == null) return lines.singleOrNull()?.takeIf { it.primary }
        val canonical = lineUUID(id) ?: return null
        return lines.singleOrNull { it.id == canonical }
    }

    fun selecting(id: String?): CallingAccounts =
        if (lines.any { it.route == id }) copy(outboundId = id) else this

    fun without(id: String): CallingAccounts =
        copy(lines = lines.filterNot { it.route == id }, outboundId = outboundId?.takeUnless { it == id })
}

internal fun lineUUID(raw: String?): String? {
    if (raw?.length != 36) return null
    return runCatching { UUID.fromString(raw).toString() }.getOrNull()?.takeIf { it.equals(raw, true) }
}

/** Stored as a single encrypted preferences value. Never expose these records to Compose or logs. */
internal data class LineCredentials(
    val id: String,
    val config: ProvisioningCredentials,
    val jwt: String,
    val deviceId: String = "",
    val gateway: String = "",
    val token: String = "",
    val gatewayDeviceId: String = "",
    val push: String = "",
    val tenantId: String,
    /** Freshly restored on this phone, waiting for its own PBX and gateway registrations. */
    val restoring: Boolean = false,
) {
    override fun toString() = "LineCredentials(redacted)"

    val sip get() = with(config) {
        SipCredentials(
            username, password, tenantDomain.ifBlank { server }, server,
            transport, port.toUShort(), null, displayName,
        )
    }

    fun account(status: LineStatus) = CallingAccount(id, config.displayName, config.username, sip.domain, false, status)

    fun encode() = JSONObject().apply {
        put("id", id)
        put("server", config.server)
        put("port", config.port)
        put("user", config.username)
        put("password", config.password)
        put("display", config.displayName)
        put("transport", config.transport)
        put("voicemail", config.voicemail)
        put("api", config.apiUrl)
        put("tenant", config.tenantDomain)
        put("tenantId", tenantId)
        put("jwt", jwt)
        put("device", deviceId)
        put("gateway", gateway)
        put("token", token)
        put("gatewayDevice", gatewayDeviceId)
        put("push", push)
        if (restoring) put("restoring", true)
    }

    companion object {
        fun decode(json: JSONObject) = with(json) {
            val config = ProvisioningCredentials(
                getString("server"), getInt("port"), getString("user"), getString("password"),
                getString("display"), getString("transport"), getString("voicemail"),
                getString("api"), getString("tenant"),
            )
            require(validateProvisioning(config) == null && config.password.isNotEmpty())
            val restoring = optBoolean("restoring", false)
            require(getString("tenantId").isNotBlank())
            if (restoring) {
                require(config.apiUrl == com.solutions5060.aria.provisioning.DEFAULT_API_URL)
                require(lineUUID(getString("tenantId")) != null && getString("gatewayDevice").isEmpty())
            } else {
                require(getString("device").isNotBlank() && getString("token").isNotBlank())
            }
            callingGateway(getString("gateway"))
            LineCredentials(
                requireNotNull(lineUUID(getString("id"))), config, getString("jwt"),
                getString("device"), getString("gateway"), getString("token"),
                getString("gatewayDevice"), getString("push"), getString("tenantId"), restoring,
            )
        }
    }
}

/** An untrusted or malformed gateway must not receive SIP credentials. */
internal fun callingGateway(raw: String): String {
    val url = raw.ifBlank { EngineManager.DEFAULT_GATEWAY_URL }
    val uri = URI(url)
    require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null)
    return url
}

internal class SavedCallingAccounts(val extra: List<LineCredentials>, val selected: String?) {
    fun encode(owner: String) = JSONObject()
        .put("owner", owner)
        .put("selected", selected)
        .put("lines", JSONArray(extra.map { it.encode() }))
        .toString()

    companion object {
        fun load(owner: String, value: String?): SavedCallingAccounts {
            val empty = SavedCallingAccounts(emptyList(), null)
            if (lineUUID(owner) == null || value.isNullOrBlank()) return empty
            return runCatching {
                val json = JSONObject(value)
                if (json.getString("owner") != owner) return empty
                val items = json.getJSONArray("lines")
                val lines = (0 until items.length()).mapNotNull { index ->
                    runCatching { LineCredentials.decode(items.getJSONObject(index)) }.getOrNull()
                }.filterNot { it.id == owner }.distinctBy { it.id }
                val selected = json.optString("selected").takeIf { id -> lines.any { it.id == id } }
                SavedCallingAccounts(lines, selected)
            }.getOrDefault(empty)
        }
    }
}
