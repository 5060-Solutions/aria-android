package com.solutions5060.aria.service

import com.solutions5060.aria.provisioning.DEFAULT_API_URL
import com.solutions5060.aria.provisioning.ProvisioningCredentials
import com.solutions5060.aria.provisioning.validateProvisioning
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64

internal const val RESTORE_RP = "aria-softphone.com"
internal const val MAX_RESTORE_LINES = 32

/** The Play credential is independent of both the app's keystore and the PBX JWT. */
internal interface RestoreKeys {
    suspend fun create(options: JSONObject): CreatedKey
    suspend fun sign(options: JSONObject): JSONObject
    suspend fun clear(): Boolean
}

/** Only an authoritative refusal to start a challenge for the phone's current
 * key is permanent. A failed or expired challenge must remain retryable. */
internal class UnknownRestoreKey : java.io.IOException("Android transfer no longer available")

internal class CreatedKey(val credential: JSONObject, val cloud: Boolean)
internal class RestoreProof(val deviceId: String, val password: String)
internal class Enrollment(val id: String, val cloud: Boolean, val preferencesSupported: Boolean)
internal data class TransferProtection(val appLock: Boolean, val encryption: Boolean)
internal class RestoredAccounts(
    val id: String,
    val lines: List<LineCredentials>,
    val protection: TransferProtection,
    val preferences: TransferPreferences? = null,
)

internal interface RestoreServer {
    suspend fun manage(primary: String, jwt: String, body: JSONObject): JSONObject
    suspend fun restore(body: JSONObject): JSONObject
}

internal fun cloudAccount(url: String): Boolean = url.trimEnd('/') == DEFAULT_API_URL

internal fun validRestoreId(id: String): Boolean =
    id.length in 1..1366 && id.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' } &&
        runCatching { Base64.getUrlDecoder().decode(id).size in 1..1024 }.getOrDefault(false)

/**
 * The one installation credential covers only proven lines registered on this handset.
 * The PBX can revoke a line independently and returns no old session or device tokens.
 */
internal class RestoreProtocol(private val keys: RestoreKeys, private val server: RestoreServer) {
    private fun action(value: String) = JSONObject().put("action", value)

    suspend fun enroll(
        jwt: String, proofs: List<RestoreProof>, protection: TransferProtection,
        beforeCreate: () -> Unit = {},
    ): Enrollment {
        require(jwt.isNotBlank() && proofs.size in 1..MAX_RESTORE_LINES)
        require(proofs.all { lineUUID(it.deviceId) != null && it.password.isNotEmpty() })
        require(proofs.distinctBy { it.deviceId }.size == proofs.size)
        val primary = proofs.first().deviceId
        val begin = server.manage(primary, jwt, action("begin"))
        val options = begin.getJSONObject("options")
        require(options.getJSONObject("rp").getString("id") == RESTORE_RP)
        require(options.getString("challenge").isNotEmpty())
        val handle = begin.getString("handle")
        // Optional on Play services 26.43+. Earlier releases simply omit the result.
        options.put("extensions", extension("support", "preferred"))
        beforeCreate()
        val created = keys.create(options)
        val id = created.credential.getString("id")
        require(validRestoreId(id))
        val supported = removeLocalData(created.credential)?.optBoolean("supported") == true
        val body = action("complete").put("handle", handle).put("credential", created.credential)
            .put("protection", JSONObject().put("app_lock", protection.appLock)
                .put("require_encryption", protection.encryption))
            .put("lines", JSONArray(proofs.map {
                JSONObject().put("device_id", it.deviceId).put("password", it.password)
            }))
        check(server.manage(primary, jwt, body).getBoolean("ok"))
        return Enrollment(id, created.cloud, supported)
    }

    suspend fun revoke(primary: String, jwt: String) {
        require(lineUUID(primary) != null && jwt.isNotBlank())
        check(server.manage(primary, jwt, action("revoke")).getBoolean("ok"))
    }

    /**
     * On a transfer without app data, first discover the opaque credential ID locally.
     * Never submit that local assertion. Authentication always needs a fresh PBX challenge.
     */
    private suspend fun discover(): String =
        keys.sign(localOptions()).getString("id").also { require(validRestoreId(it)) }

    private fun localOptions(): JSONObject {
        val nonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return JSONObject().put("rpId", RESTORE_RP)
            .put("challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(nonce))
    }

    private fun extension(operation: String, value: Any) =
        JSONObject().put("largeBlob", JSONObject().put(operation, value))

    /** Client extension results belong on the phone. Only WebAuthn proof goes to the PBX. */
    private fun removeLocalData(response: JSONObject): JSONObject? =
        response.optJSONObject("clientExtensionResults")?.remove("largeBlob") as? JSONObject

    /** A typed, non-secret preference snapshot can travel with the key even
     * without app data. This assertion stays local and cannot sign a user in. */
    suspend fun savePreferences(marker: TransferPreferences): Boolean {
        val bytes = marker.encode().toByteArray(Charsets.UTF_8)
        require(bytes.size <= TransferPreferences.MAX_BYTES)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val response = keys.sign(localOptions().put("extensions", extension("write", encoded)))
        return response.getString("id") == marker.keyId && removeLocalData(response)?.optBoolean("written") == true
    }

    private fun readPreferences(id: String, result: JSONObject?): TransferPreferences? {
        val encoded = result?.opt("blob") as? String ?: return null
        if (encoded.length !in 1..10923) return null
        return runCatching {
            val bytes = Base64.getUrlDecoder().decode(encoded)
            require(bytes.size <= TransferPreferences.MAX_BYTES)
            TransferPreferences.parse(String(bytes, Charsets.UTF_8)).takeIf { it.keyId == id }
        }.getOrNull()
    }

    suspend fun retrieve(hint: String?, onKeyFound: () -> Unit = {}): RestoredAccounts {
        val id = hint?.takeIf(::validRestoreId)
        if (id == null) {
            val current = discover()
            onKeyFound()
            return retrieveOnce(current)
        }
        return try {
            retrieveOnce(id, allowNewerKey = true)
        } catch (e: UnknownRestoreKey) {
            // The marker can be one backup older than the Google restore key.
            // Never clear the current key on the strength of a stale file.
            val current = discover()
            if (current == id) throw e
            retrieveOnce(current)
        }
    }

    private suspend fun retrieveOnce(id: String, allowNewerKey: Boolean = false): RestoredAccounts {
        val begin = try {
            server.restore(action("begin").put("credential_id", id))
        } catch (e: RestoreRefused) {
            if (e.status == 401) throw UnknownRestoreKey()
            throw e
        }
        val options = begin.getJSONObject("options")
        require(options.getString("rpId") == RESTORE_RP && options.getString("challenge").isNotEmpty())
        options.put("extensions", extension("read", true))
        val assertion = keys.sign(options)
        val actual = assertion.getString("id")
        if (actual != id) {
            require(validRestoreId(actual))
            // A valid older key may still exist on the server. Ask for one
            // new challenge for the actual key without submitting this proof.
            if (allowNewerKey) return retrieveOnce(actual, allowNewerKey = false)
            throw RestoreRefused(401)
        }
        return finish(id, begin, assertion)
    }

    private suspend fun finish(id: String, begin: JSONObject, assertion: JSONObject): RestoredAccounts {
        val local = removeLocalData(assertion)
        val body = action("complete").put("handle", begin.getString("handle")).put("credential", assertion)
        val response = server.restore(body)
        val security = response.getJSONObject("protection")
        val protection = TransferProtection(security.getBoolean("app_lock"), security.getBoolean("require_encryption"))
        val payload = response.getJSONArray("lines")
        require(payload.length() in 1..MAX_RESTORE_LINES)
        val lines = List(payload.length()) { index -> restoredLine(payload.getJSONObject(index)) }
        require(lines.distinctBy { it.id }.size == lines.size)
        return RestoredAccounts(id, lines, protection, readPreferences(id, local))
    }

    private fun restoredLine(item: JSONObject): LineCredentials = with(item) {
        val config = ProvisioningCredentials(
            server = getString("server"), port = getInt("port"), username = getString("username"),
            password = getString("password"), displayName = getString("display_name"),
            transport = getString("transport").lowercase(), voicemail = getString("voicemail"),
            apiUrl = DEFAULT_API_URL, tenantDomain = getString("tenant_domain"),
        )
        require(config.password.isNotEmpty() && config.tenantDomain.isNotBlank() && validateProvisioning(config) == null)
        LineCredentials(
            requireNotNull(lineUUID(getString("extension_id"))), config, jwt = "",
            tenantId = requireNotNull(lineUUID(getString("tenant_id"))), restoring = true,
        )
    }
}
