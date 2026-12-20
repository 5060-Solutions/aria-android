package com.solutions5060.aria.service

import android.util.Log
import com.solutions5060.aria.pbx.DeviceRemoval
import com.solutions5060.aria.pbx.RemovalAnswer
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Client for the Aria Cloud PBX REST API.
 *
 * Handles extension login + device registration, replacing the old
 * direct-to-gateway auth flow.
 */
class PbxApiClient(private val baseUrl: String) {

    companion object {
        private const val TAG = "PbxApiClient"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        // The login POST carries the SIP password and every call carries the
        // JWT: a redirect (307/308 re-send the body) must never forward them.
        // A 3xx is an error to the caller. Signed downloads opt back in below.
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * A non-2xx response. [code] lets callers tell an expired token (401) apart.
     * [deviceId] is set when a failed registration still stored the device, so
     * a gateway token can be renewed for it.
     */
    class HttpException(
        val code: Int,
        message: String,
        val deviceId: String? = null,
        /** The request field the PBX refused (`"field"` in its error body), if it named one. */
        val field: String? = null,
        /** The raw error body, for callers that read more than `error` and `field` (Hold for me's `reason`). */
        val body: String? = null,
    ) : Exception(message)

    data class LoginResult(
        val jwt: String,
        val extensionId: String,
        val tenantId: String,
    )

    data class DeviceRegisterResult(
        val deviceId: String,
        val sipDomain: String,
        val gatewayUrl: String,
        /** Empty when the PBX sent none; renew one with [renewGatewayToken]. */
        val gatewayToken: String,
        /** `udp`, `tcp` or `tls`, or null when the PBX does not say. */
        val sipTransport: String?,
        /** The port [sipTransport] belongs to, or null when the PBX does not say. */
        val sipPort: Int?,
    )

    /**
     * POST /api/v1/auth/extension-login
     */
    fun extensionLogin(
        extensionNumber: String,
        password: String,
        tenantDomain: String,
    ): LoginResult {
        val body = JSONObject().apply {
            put("extension_number", extensionNumber)
            put("password", password)
            put("tenant_domain", tenantDomain)
        }

        val request = Request.Builder()
            .url("$baseUrl/api/v1/auth/extension-login")
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()

        val response = client.newCall(request).execute()
        val responseBody = response.body?.string()
            ?: throw Exception("Empty response from server")

        if (!response.isSuccessful) {
            val errorMsg = try {
                JSONObject(responseBody).optString("error", responseBody)
            } catch (_: Exception) {
                responseBody
            }
            throw HttpException(response.code, "Login failed (${response.code}): $errorMsg")
        }

        val json = JSONObject(responseBody)
        return LoginResult(
            jwt = json.getString("token"),
            extensionId = json.getString("extension_id"),
            tenantId = json.getString("tenant_id"),
        )
    }

    /**
     * POST /api/v1/devices/register
     */
    fun registerDevice(
        jwt: String,
        pushToken: String,
        platform: String,
        /** A name for the device list (at most 100 characters); omitted from the request when null. */
        deviceName: String? = null,
        /** The app's version (at most 20 characters); omitted from the request when null. */
        appVersion: String? = null,
        additionalLine: Boolean = false,
    ): DeviceRegisterResult {
        val body = JSONObject().apply {
            // Older PBXs require push_token and will safely refuse this request.
            // Never retry a second line as a primary token takeover.
            put(if (additionalLine) "line_push_token" else "push_token", pushToken)
            put("platform", platform)
            if (deviceName != null) put("device_name", deviceName)
            if (appVersion != null) put("app_version", appVersion)
        }

        val request = Request.Builder()
            .url("$baseUrl/api/v1/devices/register")
            .addHeader("Authorization", "Bearer $jwt")
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()

        val response = client.newCall(request).execute()
        val responseBody = response.body?.string()
            ?: throw Exception("Empty response from server")

        if (!response.isSuccessful) {
            val error = try {
                JSONObject(responseBody)
            } catch (_: Exception) {
                null
            }
            val errorMsg = error?.optString("error", "")?.ifEmpty { null } ?: responseBody
            throw HttpException(
                response.code,
                "Device registration failed (${response.code}): $errorMsg",
                deviceId = error?.optString("device_id", "")?.ifEmpty { null },
            )
        }

        val json = JSONObject(responseBody)
        return DeviceRegisterResult(
            deviceId = json.getString("device_id"),
            sipDomain = json.optString("sip_domain", ""),
            gatewayUrl = json.optString("gateway_url", ""),
            gatewayToken = json.optString("gateway_token", ""),
            sipTransport = json.optString("sip_transport", "").lowercase().ifEmpty { null },
            sipPort = json.optInt("sip_port", 0).takeIf { it in 1..65535 },
        )
    }

    /**
     * POST /api/v1/devices/{id}/gateway-token — a fresh gateway token for this
     * device, for when the one from registration has expired or was never issued.
     */
    fun renewGatewayToken(jwt: String, deviceId: String): String {
        val body = send(jwt, "POST", "/api/v1/devices/${encode(deviceId)}/gateway-token", ByteArray(0).toRequestBody(null))
        val token = JSONObject(body).optString("gateway_token", "")
        if (token.isEmpty()) throw Exception("The PBX returned no gateway token")
        return token
    }

    /**
     * PUT /api/v1/devices/{id}/push-token — replaces the push token the PBX
     * holds for this device. 409 means another device already has the token.
     */
    fun updatePushToken(jwt: String, deviceId: String, pushToken: String) {
        val body = JSONObject().apply { put("push_token", pushToken) }
        send(jwt, "PUT", "/api/v1/devices/${encode(deviceId)}/push-token", body.toString().toRequestBody(JSON_MEDIA))
    }

    /**
     * POST /api/v1/devices/unregister, best effort: every outcome is only logged. Callers that
     * must not lose the removal use [removeDevice].
     */
    fun unregisterDevice(jwt: String, deviceId: String) {
        val answer = removeDevice(jwt, deviceId)
        if (answer.outcome != DeviceRemoval.DONE) Log.w(TAG, "Unregister ended as ${answer.outcome} (${answer.detail})")
    }

    /**
     * POST /api/v1/devices/unregister {"device_id"}: 204 (and 404, for a device already gone)
     * is [DeviceRemoval.DONE]; 502, other 5xx and no network are [DeviceRemoval.RETRY]. Never throws;
     * the answer carries the status or exception class for a log line.
     */
    fun removeDevice(jwt: String, deviceId: String): RemovalAnswer = try {
        val body = JSONObject().apply { put("device_id", deviceId) }
        val request = Request.Builder()
            .url("$baseUrl/api/v1/devices/unregister")
            .addHeader("Authorization", "Bearer $jwt")
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        client.newCall(request).execute().use { RemovalAnswer(DeviceRemoval.fromStatus(it.code), "HTTP ${it.code}") }
    } catch (e: Exception) {
        RemovalAnswer(DeviceRemoval.fromFailure(e), DeviceRemoval.describe(e))
    }

    // ── Self-service (voicemail) ────────────────────────────────────────

    /** GET /api/v1/me — who this credential is. */
    fun me(jwt: String): String = send(jwt, "GET", "/api/v1/me")

    /** GET /api/v1/tenants/{tenant_id}/calling/settings — the company's calling country among them. */
    fun callingSettings(jwt: String, tenantId: String): String =
        send(jwt, "GET", "/api/v1/tenants/${encode(tenantId)}/calling/settings")

    /** GET /api/v1/extensions/{ext_id}/voicemail — the extension's box (without messages). */
    fun voicemailBox(jwt: String, extensionId: String): String =
        send(jwt, "GET", "/api/v1/extensions/${encode(extensionId)}/voicemail")

    /** GET /api/v1/voicemail/boxes/{box_id}/messages — newest first. */
    fun voicemailMessages(jwt: String, boxId: String, limit: Int = 100): String =
        send(jwt, "GET", "/api/v1/voicemail/boxes/${encode(boxId)}/messages?limit=$limit")

    /** PATCH /api/v1/voicemail/messages/{id}/read */
    fun markVoicemailRead(jwt: String, messageId: String) {
        send(jwt, "PATCH", "/api/v1/voicemail/messages/${encode(messageId)}/read", ByteArray(0).toRequestBody(null))
    }

    /** DELETE /api/v1/voicemail/messages/{id} */
    fun deleteVoicemail(jwt: String, messageId: String) {
        send(jwt, "DELETE", "/api/v1/voicemail/messages/${encode(messageId)}")
    }

    /**
     * POST /api/v1/voicemail/messages/{id}/audio-grant — a short-lived token
     * that fetches this one message's audio and nothing else, for a player
     * that cannot send an Authorization header.
     */
    fun voicemailAudioGrant(jwt: String, messageId: String): String =
        send(jwt, "POST", "/api/v1/voicemail/messages/${encode(messageId)}/audio-grant", ByteArray(0).toRequestBody(null))

    /** GET /api/v1/voicemail/messages/{id}/audio?token= — streamable with the grant alone. */
    fun voicemailAudioUrl(messageId: String, grantToken: String): String =
        "$baseUrl/api/v1/voicemail/messages/${encode(messageId)}/audio?token=${encode(grantToken)}"

    // ── Self-service (features, forwards, call history) ─────────────────

    /** GET /api/v1/extensions/{ext_id}/features — DND and limits (created with defaults on first read). */
    fun features(jwt: String, extensionId: String): String =
        send(jwt, "GET", "/api/v1/extensions/${encode(extensionId)}/features")

    /** PUT /api/v1/extensions/{ext_id}/features `{"do_not_disturb": on}` — 204. Only DND is the user's to change. */
    fun setDoNotDisturb(jwt: String, extensionId: String, on: Boolean) {
        val body = JSONObject().put("do_not_disturb", on)
        send(jwt, "PUT", "/api/v1/extensions/${encode(extensionId)}/features", body.toString().toRequestBody(JSON_MEDIA))
    }

    /** GET /api/v1/extensions/{ext_id}/forwards — at most one per forward type. */
    fun forwards(jwt: String, extensionId: String): String =
        send(jwt, "GET", "/api/v1/extensions/${encode(extensionId)}/forwards")

    /**
     * POST /api/v1/extensions/{ext_id}/forwards — 201 with the forward. 409
     * when one of [forwardType] exists; 422 names a bad field.
     */
    fun createForward(
        jwt: String,
        extensionId: String,
        tenantId: String?,
        forwardType: String,
        destination: String,
        ringTimeoutSecs: Int,
        enabled: Boolean,
    ): String {
        val body = JSONObject()
            .put("forward_type", forwardType)
            .put("destination", destination)
            .put("ring_timeout_secs", ringTimeoutSecs)
            .put("enabled", enabled)
        // Ignored by current PBX releases (the tenant is the extension's), required by older ones.
        if (!tenantId.isNullOrEmpty()) body.put("tenant_id", tenantId)
        return send(jwt, "POST", "/api/v1/extensions/${encode(extensionId)}/forwards", body.toString().toRequestBody(JSON_MEDIA))
    }

    /** PUT /api/v1/forwards/{id} — partial update; returns the forward. */
    fun updateForward(jwt: String, forwardId: String, destination: String, ringTimeoutSecs: Int, enabled: Boolean): String {
        val body = JSONObject()
            .put("destination", destination)
            .put("ring_timeout_secs", ringTimeoutSecs)
            .put("enabled", enabled)
        return send(jwt, "PUT", "/api/v1/forwards/${encode(forwardId)}", body.toString().toRequestBody(JSON_MEDIA))
    }

    /** DELETE /api/v1/forwards/{id} */
    fun deleteForward(jwt: String, forwardId: String) {
        send(jwt, "DELETE", "/api/v1/forwards/${encode(forwardId)}")
    }

    /** GET /api/v1/extensions/{ext_id}/cdrs?limit= — this extension's calls, newest first (max 200). */
    fun extensionCalls(jwt: String, extensionId: String, limit: Int = 100): String =
        send(jwt, "GET", "/api/v1/extensions/${encode(extensionId)}/cdrs?limit=${limit.coerceIn(1, 200)}")

    // ── Call move (call-move contract, 2026-11-25) ──────────────────────

    /** GET /api/v1/me/calls/active — the user's answered calls, on any device. */
    fun activeCalls(jwt: String): String = send(jwt, "GET", "/api/v1/me/calls/active")

    /**
     * GET /api/v1/me/devices?sip_instance= — the user's registered devices, with nearness to [sipInstance].
     * With a null [sipInstance] the query is left out and the PBX cannot say which device is the caller's own.
     */
    fun devices(jwt: String, sipInstance: String?): String =
        send(jwt, "GET", "/api/v1/me/devices" + (sipInstance?.let { "?sip_instance=${encode(it)}" } ?: ""))

    /** POST /api/v1/me/calls `{"destination","device_id"}` — 201 `{"call_id"}`: rings only that device, then dials. */
    fun placeDeviceCall(jwt: String, destination: String, deviceId: String): String {
        val json = JSONObject().put("destination", destination).put("device_id", deviceId).toString()
        return send(jwt, "POST", "/api/v1/me/calls", json.toRequestBody(JSON_MEDIA))
    }

    /** GET /api/v1/tenants/{tid}/calls/{call_id} — `{"status":"pending|ringing|connected|failed|expired"}`. */
    fun tenantCall(jwt: String, tenantId: String, callId: String): String =
        send(jwt, "GET", "/api/v1/tenants/${encode(tenantId)}/calls/${encode(callId)}")

    /** GET /api/v1/me/devices/current?sip_instance= — this client's own device. 404 when none matches. */
    fun currentDevice(jwt: String, sipInstance: String): String =
        send(jwt, "GET", "/api/v1/me/devices/current?sip_instance=${encode(sipInstance)}")

    /**
     * POST /api/v1/me/calls/{id}/move `{"to_registration_id"}` — 202 `{"move_id"}`.
     * 404 not the user's call, 409 not answered or in a transfer, 422 device unknown or offline.
     */
    fun moveCall(jwt: String, callId: String, toRegistrationId: String): String {
        val body = JSONObject().put("to_registration_id", toRegistrationId)
        return send(jwt, "POST", "/api/v1/me/calls/${encode(callId)}/move", body.toString().toRequestBody(JSON_MEDIA))
    }

    /** GET /api/v1/me/moves/{id} — `{"status":"pending|ringing|moved|failed","detail"}`. */
    fun moveStatus(jwt: String, moveId: String): String =
        send(jwt, "GET", "/api/v1/me/moves/${encode(moveId)}")

    // ── Hold for me (2026-11-26 contract, C2) ───────────────────────────

    /**
     * POST /api/v1/me/calls/{id}/hold-for-me — 202 `HoldWait`. Both fields are optional.
     * 404 not the user's call, 409 `reason`, 422 bad greeting, 403 feature unavailable.
     */
    fun holdStart(jwt: String, callId: String, greeting: String?, displayName: String?): String {
        val body = JSONObject()
        greeting?.let { body.put("greeting", it) }
        displayName?.let { body.put("display_name", it) }
        return send(jwt, "POST", "/api/v1/me/calls/${encode(callId)}/hold-for-me", body.toString().toRequestBody(JSON_MEDIA))
    }

    /** DELETE /api/v1/me/calls/{id}/hold-for-me?action=rejoin|hang_up — 202 `HoldWait`. */
    fun holdCancel(jwt: String, callId: String, action: String): String =
        send(jwt, "DELETE", "/api/v1/me/calls/${encode(callId)}/hold-for-me?action=${encode(action)}")

    /** POST /api/v1/me/calls/{id}/hold-for-me/still-on-hold — 202; 409 when not ringing and not joined in the last 10 s. */
    fun holdStillOnHold(jwt: String, callId: String): String =
        send(jwt, "POST", "/api/v1/me/calls/${encode(callId)}/hold-for-me/still-on-hold", "".toRequestBody(JSON_MEDIA))

    /** GET /api/v1/me/hold-waits — the caller's waits that have not ended. */
    fun holdWaits(jwt: String): String = send(jwt, "GET", "/api/v1/me/hold-waits")

    /** GET /api/v1/me/hold-for-me/settings */
    fun holdSettings(jwt: String): String = send(jwt, "GET", "/api/v1/me/hold-for-me/settings")

    /** PUT /api/v1/me/hold-for-me/settings `{"greeting"}` — 200, the same shape as GET. */
    fun setHoldGreeting(jwt: String, greeting: String): String =
        send(jwt, "PUT", "/api/v1/me/hold-for-me/settings", JSONObject().put("greeting", greeting).toString().toRequestBody(JSON_MEDIA))

    // ── Call handoff and proximity ──────────────────────────────────────
    // Every devices/current/* route names this device by its +sip.instance
    // (`urn:uuid:<pbx device id>`), which must be registered: 422 if missing,
    // 404 if no registered device has it.

    /** GET /api/v1/me/call-handoff */
    fun callHandoff(jwt: String): String = send(jwt, "GET", "/api/v1/me/call-handoff")

    /** PUT /api/v1/me/call-handoff — the fields given are set, the rest kept. */
    fun setCallHandoff(jwt: String, json: String): String =
        send(jwt, "PUT", "/api/v1/me/call-handoff", json.toRequestBody(JSON_MEDIA))

    /** POST /api/v1/me/devices/current/proximity?sip_instance= `{"network_hash","ble_seen"}` — 200 `{"nearby":[…]}`. */
    fun reportProximity(jwt: String, sipInstance: String, json: String) {
        send(jwt, "POST", "/api/v1/me/devices/current/proximity?sip_instance=${encode(sipInstance)}", json.toRequestBody(JSON_MEDIA))
    }

    /**
     * [reportProximity] that a cancelled coroutine aborts: the call is enqueued and
     * canceled with the coroutine, so a stalled socket is closed at once instead of
     * running to its timeout. Returns the response body; throws [HttpException] on a non-2xx answer.
     */
    suspend fun reportProximityCancellable(jwt: String, sipInstance: String, json: String): String {
        val request = Request.Builder()
            .url("$baseUrl/api/v1/me/devices/current/proximity?sip_instance=${encode(sipInstance)}")
            .addHeader("Authorization", "Bearer $jwt")
            .method("POST", json.toRequestBody(JSON_MEDIA))
            .build()
        return suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            val responseBody = it.body?.string().orEmpty()
                            if (!it.isSuccessful) throw httpException(it.code, responseBody)
                            responseBody
                        }
                    }
                    if (cont.isActive) cont.resumeWith(result)
                }
            })
        }
    }

    /** POST /api/v1/me/devices/current/context?sip_instance= `{"event":"left_network"}` — `{"action","call_id","move_id"}`. */
    fun postContext(jwt: String, sipInstance: String, json: String): String =
        send(jwt, "POST", "/api/v1/me/devices/current/context?sip_instance=${encode(sipInstance)}", json.toRequestBody(JSON_MEDIA))

    /** GET /api/v1/me/devices/current/ble-token?sip_instance= — `{"token","rotates_at"}`; 403 unless `ble_opt_in`. */
    fun bleToken(jwt: String, sipInstance: String): String =
        send(jwt, "GET", "/api/v1/me/devices/current/ble-token?sip_instance=${encode(sipInstance)}")

    // ── Messaging (SMS/MMS inboxes) ─────────────────────────────────────

    /** GET .../messaging/inboxes — the numbers this seat may read and reply on. */
    fun messagingInboxes(jwt: String, tenantId: String): String =
        send(jwt, "GET", "/api/v1/tenants/${encode(tenantId)}/messaging/inboxes")

    /** GET .../inboxes/{did}/conversations — most recent first. */
    fun messagingConversations(jwt: String, tenantId: String, didId: String, limit: Int = 100): String =
        send(jwt, "GET", "${messagingPath(tenantId, didId)}/conversations?limit=${limit.coerceIn(1, 500)}")

    /** GET .../inboxes/{did}/conversations/{number} — newest first. */
    fun messagingThread(jwt: String, tenantId: String, didId: String, number: String, limit: Int = 100): String =
        send(jwt, "GET", "${messagingPath(tenantId, didId)}/conversations/${encode(number)}?limit=${limit.coerceIn(1, 500)}")

    /**
     * POST .../inboxes/{did}/messages — 201 with the message, 200 for a retry
     * of [idempotencyKey]. 422 names `to` or `body`; 502 is a carrier refusal
     * (the message stays in the thread as failed).
     */
    fun sendMessage(
        jwt: String,
        tenantId: String,
        didId: String,
        to: String,
        body: String,
        attachmentIds: List<String>,
        idempotencyKey: String,
    ): String {
        val json = JSONObject().put("to", to).put("body", body)
        if (attachmentIds.isNotEmpty()) json.put("attachment_ids", org.json.JSONArray(attachmentIds))
        return send(
            jwt,
            "POST",
            "${messagingPath(tenantId, didId)}/messages",
            json.toString().toRequestBody(JSON_MEDIA),
            headers = mapOf("Idempotency-Key" to idempotencyKey),
        )
    }

    /** POST .../messaging/attachments (multipart `file`) — an unsent upload to name in `attachment_ids`. */
    fun uploadMessageAttachment(jwt: String, tenantId: String, bytes: ByteArray, contentType: String, fileName: String): String {
        val form = okhttp3.MultipartBody.Builder()
            .setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("file", fileName, bytes.toRequestBody(contentType.toMediaType()))
            .build()
        return send(jwt, "POST", "/api/v1/tenants/${encode(tenantId)}/messaging/attachments", form)
    }

    /** GET .../messaging/attachments/{id} — the file's bytes. */
    fun messageAttachmentBytes(jwt: String, tenantId: String, attachmentId: String): ByteArray {
        val request = Request.Builder()
            .url("$baseUrl/api/v1/tenants/${encode(tenantId)}/messaging/attachments/${encode(attachmentId)}")
            .addHeader("Authorization", "Bearer $jwt")
            .get()
            .build()
        // Attachments are served as a redirect to signed storage. OkHttp drops
        // the Authorization header when the host changes, and https never
        // follows to http (followSslRedirects stays off).
        val follow = client.newBuilder().followRedirects(true).build()
        follow.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw httpException(response.code, response.body?.string().orEmpty())
            return response.body?.bytes() ?: ByteArray(0)
        }
    }

    // ── Internal chat (extension to extension) ──────────────────────────

    /** GET /api/v1/extensions/{ext}/messages?peer_id=&limit= — one conversation; the PBX requires `peer_id`. */
    fun chatMessages(jwt: String, extensionId: String, peerId: String, limit: Int = 50): String =
        send(jwt, "GET", "/api/v1/extensions/${encode(extensionId)}/messages?peer_id=${encode(peerId)}&limit=${limit.coerceIn(1, 500)}")

    /**
     * POST /api/v1/extensions/{ext}/messages — the PBX needs `tenant_id` in the body (not in its OpenAPI yet).
     * A [clientMessageId] (at most 64 characters) makes a repeat of the same send safe: the PBX answers 200
     * with the original message instead of 201 and a second one.
     */
    fun sendChat(
        jwt: String,
        extensionId: String,
        tenantId: String,
        toExtensionId: String,
        body: String,
        clientMessageId: String? = null,
    ): String {
        val json = JSONObject().put("tenant_id", tenantId).put("to_extension_id", toExtensionId).put("body", body)
        if (clientMessageId != null) json.put("client_message_id", clientMessageId)
        return send(jwt, "POST", "/api/v1/extensions/${encode(extensionId)}/messages", json.toString().toRequestBody(JSON_MEDIA))
    }

    /** PATCH /api/v1/messages/{id}/read */
    fun markChatRead(jwt: String, messageId: String) {
        send(jwt, "PATCH", "/api/v1/messages/${encode(messageId)}/read", ByteArray(0).toRequestBody(null))
    }

    /**
     * GET /api/v1/extensions/{ext}/chat/conversations — the people this extension chats with,
     * newest first, at most [limit] (the PBX allows 1 to 100).
     */
    fun chatConversations(jwt: String, extensionId: String, limit: Int = 50): String =
        send(jwt, "GET", "/api/v1/extensions/${encode(extensionId)}/chat/conversations?limit=$limit")

    // ── Company directory (2026-12-11 contract) ─────────────────────────

    /** A conditional GET's answer: a fresh body with its ETag, or 304 for the copy the caller holds. */
    sealed interface Conditional<out T> {
        data class Fresh<T>(val value: T, val etag: String?) : Conditional<T>
        data object NotModified : Conditional<Nothing>
    }

    /**
     * GET /api/v1/me/directory — the company's people and groups. With [etag] (the `version` the caller
     * holds, as the PBX quoted it) a 304 answers [Conditional.NotModified]. 404 or 405 (a PBX without the
     * route) throw [HttpException] like any other refusal.
     */
    fun directory(jwt: String, etag: String?): Conditional<String> {
        val request = Request.Builder()
            .url("$baseUrl/api/v1/me/directory")
            .addHeader("Authorization", "Bearer $jwt")
            .apply { etag?.let { header("If-None-Match", it) } }
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 304) return Conditional.NotModified
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw httpException(response.code, body)
            return Conditional.Fresh(body, response.header("ETag"))
        }
    }

    /**
     * GET the directory photo at [path] (the entry's relative `photo.url`) in [size] px (96, 192 or 512),
     * with [etag] for a 304. Null for a path that does not resolve to this PBX: the session is never sent
     * to another host.
     */
    fun directoryPhoto(jwt: String, path: String, size: Int, etag: String?): Conditional<ByteArray>? {
        val url = directoryPhotoUrl(path, size) ?: return null
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $jwt")
            .apply { etag?.let { header("If-None-Match", it) } }
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 304) return Conditional.NotModified
            if (!response.isSuccessful) throw httpException(response.code, response.body?.string().orEmpty())
            return Conditional.Fresh(response.body?.bytes() ?: ByteArray(0), response.header("ETag"))
        }
    }

    /** [path] resolved against the API base with `?size=`, or null when it would leave this PBX's origin. */
    internal fun directoryPhotoUrl(path: String, size: Int): okhttp3.HttpUrl? {
        val base = baseUrl.toHttpUrlOrNull() ?: return null
        // A root-relative path sits under the API base as every other call does (a base may carry a path prefix).
        val resolved = (if (path.startsWith("/") && !path.startsWith("//")) "${baseUrl.trimEnd('/')}$path".toHttpUrlOrNull() else base.resolve(path))
            ?: return null
        if (resolved.scheme != base.scheme || resolved.host != base.host || resolved.port != base.port) return null
        return resolved.newBuilder().setQueryParameter("size", size.toString()).build()
    }

    /** PUT /api/v1/me/photo — the raw image ([contentType] `image/jpeg`, `image/png` or `image/webp`, at most 5 MB). */
    fun putMyPhoto(jwt: String, bytes: ByteArray, contentType: String) {
        send(jwt, "PUT", "/api/v1/me/photo", bytes.toRequestBody(contentType.toMediaType()))
    }

    /** DELETE /api/v1/me/photo */
    fun deleteMyPhoto(jwt: String) {
        send(jwt, "DELETE", "/api/v1/me/photo")
    }

    /** The event socket's URL (`wss://…/api/v1/ws`); the session goes in the Authorization header. */
    fun eventSocketRequest(jwt: String): Request {
        val http = baseUrl.trimEnd('/')
        val ws = when {
            http.startsWith("https://") -> "wss://" + http.removePrefix("https://")
            http.startsWith("http://") -> "ws://" + http.removePrefix("http://")
            else -> http
        }
        return Request.Builder().url("$ws/api/v1/ws").addHeader("Authorization", "Bearer $jwt").build()
    }

    /** The shared client, for the event socket (no read timeout, pings to keep it open). */
    fun socketClient(): OkHttpClient = client.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    private fun messagingPath(tenantId: String, didId: String) =
        "/api/v1/tenants/${encode(tenantId)}/messaging/inboxes/${encode(didId)}"

    private fun httpException(code: Int, responseBody: String): HttpException {
        val error = try {
            JSONObject(responseBody)
        } catch (_: Exception) {
            null
        }
        val errorMsg = error?.optString("error", "")?.ifEmpty { null } ?: "HTTP $code"
        return HttpException(code, errorMsg, field = error?.optString("field", "")?.ifEmpty { null }, body = responseBody)
    }

    private fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    private fun send(
        jwt: String,
        method: String,
        path: String,
        body: okhttp3.RequestBody? = null,
        headers: Map<String, String> = emptyMap(),
    ): String {
        val request = Request.Builder()
            .url("$baseUrl$path")
            .addHeader("Authorization", "Bearer $jwt")
            .apply { headers.forEach { (k, v) -> addHeader(k, v) } }
            .method(method, body)
            .build()
        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw httpException(response.code, responseBody)
            return responseBody
        }
    }
}
