package com.solutions5060.aria.wear.messages

import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.PbxApiClient
import org.json.JSONArray
import org.json.JSONObject

/** The account has no tenant id, which the PBX needs to send a chat message. */
class NoTenantException : IllegalStateException("No tenant")

/** Someone this extension chats with: [extensionId] is the PBX id, [number] the extension number. */
data class ChatPeer(
    val extensionId: String,
    val name: String,
    val number: String,
    val unread: Int,
    val lastBody: String,
    /** RFC 3339. */
    val lastAt: String,
)

/** One internal chat message; it is the peer's when [fromExtensionId] is the peer's id. */
data class ChatMessage(
    val id: String,
    val fromExtensionId: String,
    val body: String,
    val read: Boolean,
    /** RFC 3339. */
    val createdAt: String,
)

/**
 * Internal chat between extensions. The PBX has no conversation list yet
 * (`GET /extensions/{ext}/chat/conversations` is proposed), so the list may
 * not exist; every method blocks on the network.
 */
class ChatApi(
    private val api: PbxApiClient,
    private val auth: PbxAuth,
    private val tenantId: () -> String?,
) {

    /** Null when the PBX has no conversation list (404/405): the Chat section is hidden. */
    fun conversations(): List<ChatPeer>? = try {
        parsePeers(auth.withAuth { api.chatConversations(it, auth.extensionId()) })
    } catch (e: PbxApiClient.HttpException) {
        if (e.code == 404 || e.code == 405) null else throw e
    }

    /** The conversation with [peerId], in the order the PBX gives it. */
    fun messages(peerId: String): List<ChatMessage> =
        parseMessages(auth.withAuth { api.chatMessages(it, auth.extensionId(), peerId) })

    /** Sends [body] to [peerId]. Fails with [IllegalStateException], before any request, when the tenant is unknown. */
    fun send(peerId: String, body: String): ChatMessage {
        val tenant = tenantId() ?: throw NoTenantException()
        return parseMessage(JSONObject(auth.withAuth { api.sendChat(it, auth.extensionId(), tenant, peerId, body) }))
    }

    fun markRead(messageId: String) {
        auth.withAuth { api.markChatRead(it, messageId) }
    }

    private fun parsePeers(body: String): List<ChatPeer> {
        val a = JSONArray(body)
        return (0 until a.length()).map { i ->
            val j = a.getJSONObject(i)
            ChatPeer(
                extensionId = j.getString("extension_id"),
                name = j.optString("name"),
                number = j.optString("number"),
                unread = j.optInt("unread", 0),
                lastBody = j.optString("last_body"),
                lastAt = j.optString("last_at"),
            )
        }
    }

    private fun parseMessages(body: String): List<ChatMessage> {
        val a = JSONArray(body)
        return (0 until a.length()).map { parseMessage(a.getJSONObject(it)) }
    }

    private fun parseMessage(j: JSONObject) = ChatMessage(
        id = j.getString("id"),
        fromExtensionId = j.optString("from_extension_id"),
        body = j.optString("body"),
        read = j.optBoolean("is_read", false),
        createdAt = j.optString("created_at"),
    )
}
