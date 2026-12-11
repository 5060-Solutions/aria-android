package com.solutions5060.aria.wear.messages

import com.solutions5060.aria.messaging.Conversation
import com.solutions5060.aria.messaging.MessagingJson

/** One row of the merged Messages list: an SMS conversation or an internal chat. */
sealed interface MessageListItem {
    val key: String
    val lastAt: String
    val unread: Boolean

    data class Sms(val didId: String, val conversation: Conversation, override val unread: Boolean) : MessageListItem {
        override val key get() = unreadKey(didId, conversation.remoteNumber)
        override val lastAt get() = conversation.lastAt
    }

    data class Chat(val peer: ChatPeer) : MessageListItem {
        override val key get() = "chat|" + peer.extensionId
        override val lastAt get() = peer.lastAt
        override val unread get() = peer.unread > 0
    }
}

object MessageList {
    /** SMS conversations and chats in one list, newest first; an unreadable time sorts last. */
    fun merge(state: MessagesUiState): List<MessageListItem> {
        val sms = state.allConversations().map { (didId, conversation) ->
            MessageListItem.Sms(didId, conversation, unreadKey(didId, conversation.remoteNumber) in state.unread)
        }
        val chats = state.chats.map { MessageListItem.Chat(it) }
        return (sms + chats).sortedByDescending { MessagingJson.epochMillis(it.lastAt) ?: Long.MIN_VALUE }
    }
}
