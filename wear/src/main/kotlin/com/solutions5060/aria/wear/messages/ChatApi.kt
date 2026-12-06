package com.solutions5060.aria.wear.messages

import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.PbxApiClient
import org.json.JSONArray
import org.json.JSONObject

/** The PBX takes a client_message_id of 1 to 64 printable ASCII characters without whitespace, and answers 422 otherwise. */
fun isValidClientMessageId(id: String): Boolean = id.length in 1..64 && id.all { it in '!'..'~' }

/** The account has no tenant id, which the PBX needs to send a chat message. */
class NoTenantException : IllegalStateException("No tenant")

/** The PBX answered 403: this user has no chat access, which is a state rather than a failure. */
class NoChatAccessException : IllegalStateException("No chat access")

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

/** Internal chat between extensions; every method blocks on the network. */
class ChatApi(
    private val api: PbxApiClient,
    private val auth: PbxAuth,
    private val tenantId: () -> String?,
) {

    /**
     * The people this extension chats with, newest first. Throws [NoChatAccessException] on 403 and
     * the original failure on anything else (404, 5xx, network).
     */
    fun conversations(): List<ChatPeer> = try {
        parsePeers(auth.withAuth { api.chatConversations(it, auth.extensionId(), CONVERSATIONS) })
    } catch (e: PbxApiClient.HttpException) {
        if (e.code == 403) throw NoChatAccessException() else throw e
    }

    /** The conversation with [peerId], in the order the PBX gives it. */
    fun messages(peerId: String): List<ChatMessage> =
        parseMessages(auth.withAuth { api.chatMessages(it, auth.extensionId(), peerId) })

    /**
     * Sends [body] to [peerId]; the same [clientMessageId] makes the PBX answer a repeat with the
     * original message (200) instead of storing it twice. Fails with [NoTenantException], before any
     * request, when the tenant is unknown.
     */
    fun send(peerId: String, body: String, clientMessageId: String? = null): ChatMessage {
        val tenant = tenantId() ?: throw NoTenantException()
        return parseMessage(
            JSONObject(auth.withAuth { api.sendChat(it, auth.extensionId(), tenant, peerId, body, clientMessageId) }),
        )
    }

    fun markRead(messageId: String) {
        auth.withAuth { api.markChatRead(it, messageId) }
    }

    private fun parsePeers(body: String): List<ChatPeer> {
        val a = JSONArray(body)
        return (0 until a.length()).map { i ->
            val j = a.getJSONObject(i)
            ChatPeer(
                extensionId = j.getString("peer_id"),
                name = j.optString("display_name"),
                number = j.optString("extension_number"),
                unread = j.optInt("unread_count", 0),
                lastBody = j.optString("last_message_preview"),
                lastAt = j.optString("last_message_at"),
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

    private companion object {
        const val CONVERSATIONS = 50
    }
}
