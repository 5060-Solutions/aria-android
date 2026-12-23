package com.solutions5060.aria.service

import com.solutions5060.aria.provisioning.DEFAULT_API_URL
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoreProtocolTest {
    private val owner = "658a28bb-1b09-45e4-b14e-228623b9ff2e"
    private val second = "fea89a76-1aa7-418b-83d7-73768bf7a277"
    private val protection = TransferProtection(true, true)
    private val keyId = "cmVzdG9yZS1rZXk"
    private val oldKey = "b2xkLWtleQ"

    private fun line(id: String, tenant: String) = JSONObject()
        .put("extension_id", id).put("tenant_id", id)
        .put("server", "calls.example.net").put("port", 5061)
        .put("username", "1001").put("display_name", "Support")
        .put("password", "fixture-password").put("voicemail", "*97")
        .put("transport", "tls").put("tenant_domain", tenant)
        // The phone never trusts or copies these fields.
        .put("api_url", "https://other.example").put("jwt", "stale")
        .put("device_id", "stale").put("gateway_token", "stale").put("push", "stale")

    private inner class Keys : RestoreKeys {
        val signatures = mutableListOf<String>()
        var created = false
        var absent = false
        var supportsSettings = false
        var blob: String? = null
        private fun response(result: JSONObject) = JSONObject().put("id", keyId)
            .put("clientExtensionResults", JSONObject().put("largeBlob", result))
        override suspend fun create(options: JSONObject): CreatedKey {
            created = true
            assertFalse(options.toString().contains("password"))
            assertEquals("preferred", options.getJSONObject("extensions").getJSONObject("largeBlob").getString("support"))
            return CreatedKey(
                if (supportsSettings) response(JSONObject().put("supported", true)) else JSONObject().put("id", keyId),
                cloud = false,
            )
        }

        override suspend fun sign(options: JSONObject): JSONObject {
            if (absent) error("no key")
            assertEquals(RESTORE_RP, options.getString("rpId"))
            signatures.add(options.getString("challenge"))
            val operation = options.optJSONObject("extensions")?.optJSONObject("largeBlob")
            val json = when {
                !supportsSettings || operation == null -> JSONObject().put("id", keyId)
                operation.has("write") -> {
                    blob = operation.getString("write")
                    response(JSONObject().put("written", true))
                }
                else -> {
                    assertTrue(operation.getBoolean("read"))
                    response(JSONObject().put("blob", blob))
                }
            }
            return json.put("proof", signatures.last())
        }
        override suspend fun clear() = true
    }

    private inner class Server : RestoreServer {
        val bodies = mutableListOf<JSONObject>()
        var rp = RESTORE_RP
        var result = JSONArray().put(line(owner, "one.example")).put(line(second, "two.example"))
        override suspend fun manage(primary: String, jwt: String, body: JSONObject): JSONObject {
            bodies.add(body)
            assertEquals(owner, primary)
            assertEquals("session", jwt)
            return when (body.getString("action")) {
                "begin" -> JSONObject().put("handle", "enroll").put("options", JSONObject()
                    .put("rp", JSONObject().put("id", rp)).put("challenge", "register"))
                "complete", "revoke" -> JSONObject().put("ok", true)
                else -> error("unexpected")
            }
        }

        override suspend fun restore(body: JSONObject): JSONObject {
            bodies.add(body)
            return when (body.getString("action")) {
                "begin" -> {
                    if (body.getString("credential_id") == oldKey) throw RestoreRefused(401)
                    JSONObject().put("handle", "sign").put("options", JSONObject()
                        .put("rpId", rp).put("challenge", "from-server"))
                }
                "complete" -> {
                    assertEquals("sign", body.getString("handle"))
                    assertEquals("from-server", body.getJSONObject("credential").getString("proof"))
                    JSONObject().put("lines", result).put("protection",
                        JSONObject().put("app_lock", true).put("require_encryption", true))
                }
                else -> error("unexpected")
            }
        }
    }

    @Test fun oneKeyProvesBothAccountsAndReportsLocalOnlyTransfer() = runTest {
        val server = Server()
        val keys = Keys()
        val protocol = RestoreProtocol(keys, server)
        val proofs = listOf(RestoreProof(owner, "first-secret"), RestoreProof(second, "second-secret"))
        val result = protocol.enroll("session", proofs, protection)
        assertFalse(result.cloud)
        assertFalse(result.preferencesSupported)
        assertEquals(keyId, result.id)
        assertEquals(2, server.bodies.size)
        assertEquals(2, server.bodies[1].getJSONArray("lines").length())
        assertEquals("second-secret", server.bodies[1].getJSONArray("lines").getJSONObject(1).getString("password"))
        protocol.revoke(owner, "session")
        assertEquals("revoke", server.bodies.last().getString("action"))
    }

    @Test fun restoresBothTenantsWithNoOldIdentityAndPreservesSelectedLine() = runTest {
        val server = Server()
        val keys = Keys()
        val result = RestoreProtocol(keys, server).retrieve(keyId)
        assertEquals(protection, result.protection)
        assertEquals(listOf("from-server"), keys.signatures)
        assertEquals(listOf(owner, second), result.lines.map { it.id })
        assertEquals(listOf("one.example", "two.example"), result.lines.map { it.config.tenantDomain })
        for (line in result.lines) {
            assertTrue(line.restoring)
            assertEquals(DEFAULT_API_URL, line.config.apiUrl)
            assertTrue(listOf(line.gateway, line.gatewayDeviceId, line.token, line.push, line.deviceId, line.jwt).all { it.isEmpty() })
            assertFalse(line.toString().contains("fixture"))
        }
        val saved = SavedCallingAccounts(result.lines.drop(1), second).encode(owner)
        val rebooted = SavedCallingAccounts.load(owner, saved)
        assertEquals(second, rebooted.selected)
        assertTrue(rebooted.extra.single().restoring)
        assertTrue(SavedCallingAccounts.load(second, saved).extra.isEmpty())
    }

    private fun settings(key: String = keyId, selection: String = second, revision: Long = 5L) =
        TransferPreferences.parse(JSONObject()
            .put("v", 1).put("credential", key).put("outbound", selection).put("revision", revision)
            .put("language", "de").put("options", JSONObject().put("calling", JSONObject())
                .put("appearance", JSONObject()).put("voice", JSONObject().put("strong", true))).toString())

    @Test fun preferencesCanFollowTheKeyWithoutAppDataAndNeverTravelToThePbx() = runTest {
        val keys = Keys().also { it.supportsSettings = true }
        val server = Server()
        val protocol = RestoreProtocol(keys, server)
        var creating = false
        val enrolled = protocol.enroll("session", listOf(RestoreProof(owner, "sample")), protection) {
            assertFalse(keys.created)
            creating = true
        }
        assertTrue(creating && enrolled.preferencesSupported)
        val snapshot = settings()
        assertTrue(protocol.savePreferences(snapshot))
        val encoded = requireNotNull(keys.blob)
        assertFalse(encoded.contains('='))
        val restored = protocol.retrieve(null)
        assertEquals(second, TransferPreferences.newest(restored, null)?.outbound)
        assertEquals("de", restored.preferences?.language)
        assertEquals(second, TransferPreferences.newest(restored, settings(selection = owner, revision = 1))?.outbound)
        assertEquals(owner, TransferPreferences.newest(restored, settings(selection = owner, revision = 9))?.outbound)
        assertEquals(second, TransferPreferences.newest(restored, settings(oldKey, owner, 10))?.outbound)
        val network = server.bodies.toString()
        assertFalse(network.contains(encoded))
        assertFalse(network.contains("largeBlob"))
        assertFalse(network.contains("strong"))
        assertFalse(network.contains(keys.signatures.first()))
    }

    @Test fun anUnreadableOrUnrelatedSnapshotCannotBlockAValidSignInOrChooseALine() = runTest {
        val keys = Keys().also { it.supportsSettings = true }
        val server = Server()
        val protocol = RestoreProtocol(keys, server)
        val mismatch = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(settings(oldKey).encode().toByteArray())
        for (blob in listOf("not base64", "a".repeat(22000), mismatch)) {
            keys.blob = blob
            val accounts = protocol.retrieve(keyId)
            assertEquals(2, accounts.lines.size)
            assertNull(accounts.preferences)
            assertFalse(server.bodies.toString().contains(blob))
        }
    }

    @Test fun noAppBackupStillWorksAndOnlyTheServerChallengeIsSubmitted() = runTest {
        val server = Server()
        val keys = Keys()
        RestoreProtocol(keys, server).retrieve(null)
        assertEquals(2, keys.signatures.size)
        assertEquals(2, server.bodies.size)
        assertFalse(server.bodies.toString().contains(keys.signatures.first()))
        assertEquals("from-server", keys.signatures.last())
    }

    @Test fun outdatedMarkerUsesTheCurrentKeyAndCannotChooseTheWrongAccount() = runTest {
        val server = Server()
        val keys = Keys()
        val accounts = RestoreProtocol(keys, server).retrieve(oldKey)
        assertEquals(keyId, accounts.id)
        assertEquals(3, server.bodies.size)
        assertEquals(2, keys.signatures.size)
    }

    @Test fun offlineRestoreLeavesTheKeyAvailableForTheNextLaunch() = runTest {
        val keys = Keys()
        val working = Server()
        val offline = object : RestoreServer by working {
            override suspend fun restore(body: JSONObject): JSONObject = throw java.io.IOException("offline")
        }
        val result = runCatching { RestoreProtocol(keys, offline).retrieve(keyId) }
        assertTrue(result.exceptionOrNull() is java.io.IOException)
        assertTrue(keys.signatures.isEmpty())
        var keyFound = false
        val keyOnly = runCatching { RestoreProtocol(keys, offline).retrieve(null) { keyFound = true } }
        assertTrue(keyFound && keyOnly.isFailure)
        assertEquals(2, RestoreProtocol(keys, working).retrieve(keyId).lines.size)
    }

    @Test fun onlyARefusedCurrentKeyIsPermanentAndExpiredChallengesAreRetryable() = runTest {
        for (hint in listOf(keyId, null, oldKey)) {
            val keys = Keys()
            val working = Server()
            val revoked = object : RestoreServer by working {
                override suspend fun restore(body: JSONObject): JSONObject = throw RestoreRefused(401)
            }
            val refusal = runCatching { RestoreProtocol(keys, revoked).retrieve(hint) }
            assertTrue(refusal.exceptionOrNull() is UnknownRestoreKey)
            assertEquals(1, keys.signatures.size)
            val expired = object : RestoreServer by working {
                override suspend fun restore(body: JSONObject): JSONObject {
                    if (body.getString("action") == "complete") throw RestoreRefused(401)
                    return working.restore(body)
                }
            }
            val failure = runCatching { RestoreProtocol(keys, expired).retrieve(hint) }
            assertTrue(failure.exceptionOrNull() is RestoreRefused)
            assertEquals(2, RestoreProtocol(keys, working).retrieve(hint).lines.size)
        }
    }

    @Test fun aStillValidOldFileCannotSendTheNewKeyProofForTheOldAccount() = runTest {
        val keys = Keys()
        val current = Server()
        val mixed = object : RestoreServer by current {
            override suspend fun restore(body: JSONObject): JSONObject {
                if (body.optString("credential_id") == oldKey) return JSONObject()
                    .put("handle", "other-account")
                    .put("options", JSONObject().put("rpId", RESTORE_RP).put("challenge", "old"))
                return current.restore(body)
            }
        }
        val restored = RestoreProtocol(keys, mixed).retrieve(oldKey)
        assertEquals(keyId, restored.id)
        assertEquals(listOf("old", "from-server"), keys.signatures)
        assertFalse(current.bodies.toString().contains("other-account"))
    }

    @Test fun missingKeyDoesNotContactTheServiceOnAnEmptyInstall() = runTest {
        val server = Server()
        val keys = Keys().also { it.absent = true }
        var keyFound = false
        assertTrue(runCatching { RestoreProtocol(keys, server).retrieve(null) { keyFound = true } }.isFailure)
        assertFalse(keyFound)
        assertTrue(server.bodies.isEmpty())
    }

    @Test fun noSigningOrEnrollmentForAnotherRelyingParty() = runTest {
        val server = Server().also { it.rp = "other.example" }
        val keys = Keys()
        val protocol = RestoreProtocol(keys, server)
        assertTrue(runCatching { protocol.retrieve(keyId) }.isFailure)
        assertTrue(runCatching { protocol.enroll("session", listOf(RestoreProof(owner, "secret")), protection) }.isFailure)
        assertFalse(keys.created)
        assertTrue(keys.signatures.isEmpty())
        assertFalse(server.bodies.toString().contains("secret"))
        assertTrue(cloudAccount("$DEFAULT_API_URL/"))
        listOf("$DEFAULT_API_URL.other", "$DEFAULT_API_URL@other.example", "http://api.ariaroute.com", "https://other.example")
            .forEach { assertFalse(cloudAccount(it)) }
    }

    @Test fun malformedDuplicateAndEmptyTransfersCannotReplaceAnAccount() = runTest {
        val server = Server()
        val protocol = RestoreProtocol(Keys(), server)
        for (payload in listOf(
            JSONArray(), JSONArray().put(line(owner, "one.example")).put(line(owner, "other.example")),
            JSONArray().put(line(owner, "one.example").put("password", "")),
            JSONArray().put(line(owner, "one.example").put("server", "https://wrong.example")),
            JSONArray().put(line("invalid", "one.example")),
        )) {
            server.result = payload
            assertTrue(runCatching { protocol.retrieve(keyId) }.isFailure)
        }
        assertFalse(validRestoreId("not/a/key"))
        assertFalse(validRestoreId("x".repeat(1400)))
    }

    @Test fun aWatchOptOutIsOptionalAndOnlyABooleanCanDisableIt() {
        val original = JSONObject(settings().encode())
        val options = original.getJSONObject("options")
        assertFalse(options.has("watch_auto_setup"))
        options.put("watch", JSONObject().put("node_id", "old-node"))
        for (value in listOf(false, true, "false", 0, JSONObject.NULL)) {
            options.put("watch_auto_setup", value)
            val saved = TransferPreferences.parse(original.toString()).encode()
            assertFalse(saved.contains("old-node"))
            val cleaned = JSONObject(saved).getJSONObject("options")
            assertEquals(value == false, cleaned.has("watch_auto_setup"))
            if (value == false) assertFalse(cleaned.getBoolean("watch_auto_setup"))
        }
    }

    @Test fun transferMarkerIsStrictlyAllowlistedInBothDirections() = runTest {
        val marker = JSONObject().put("v", 1).put("credential", keyId).put("outbound", second)
            .put("language", "es").put("api_url", "forbidden")
            .put("options", JSONObject().put("calling", JSONObject()
                .put("sip_password", "forbidden").put("jwt", "forbidden").put("video_calls", true)
                .put("app_lock_enabled", true).put("app_lock_timeout_secs", 999999)
                .put("codec_order", "PCMA:1,forbidden").put("require_encryption", true)
                .put("device_id", "forbidden").put("ai_transcribe_calls", true))
                .put("appearance", JSONObject().put("theme_mode", "dark").put("uri", "forbidden"))
                .put("voice", JSONObject().put("strong", true).put("history", "forbidden")))
        val parsed = TransferPreferences.parse(marker.toString())
        val output = parsed.encode()
        assertFalse(output.contains("forbidden"))
        assertFalse(output.contains("ai_transcribe_calls"))
        assertFalse(output.contains("999999"))
        assertTrue(output.contains("PCMA:1"))
        assertTrue(output.contains("require_encryption"))
        assertTrue(output.contains("app_lock_enabled"))
        assertTrue(output.contains("strong"))
        assertEquals("es", parsed.language)
        val lines = RestoreProtocol(Keys(), Server()).retrieve(keyId).lines.drop(1)
        assertEquals(second, parsed.selected(lines))
        assertNull(parsed.selected(emptyList()))
        assertTrue(runCatching { TransferPreferences.parse(marker.put("v", 9).toString()) }.isFailure)
    }
}
