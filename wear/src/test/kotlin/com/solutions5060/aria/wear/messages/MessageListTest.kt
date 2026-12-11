package com.solutions5060.aria.wear.messages

import com.solutions5060.aria.messaging.Conversation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageListTest {
    private fun sms(number: String, at: String) =
        Conversation(number, 1, "hi", "inbound", "received", at, false, false)

    @Test fun mergesSmsAndChatsNewestFirst() {
        val state = MessagesUiState(
            conversations = mapOf(
                "d1" to listOf(sms("+13035550199", "2026-12-05T10:12:00Z"), sms("+17205550123", "2026-12-04T18:30:00Z")),
            ),
            chats = listOf(
                ChatPeer("e2", "Maria", "102", unread = 1, lastBody = "Can you take the 2pm?", lastAt = "2026-12-05T10:30:00Z"),
                ChatPeer("e3", "", "103", unread = 0, lastBody = "Done", lastAt = "2026-12-03T14:00:00Z"),
            ),
            unread = setOf(unreadKey("d1", "+13035550199")),
        )
        val merged = MessageList.merge(state)
        assertEquals(
            listOf("chat|e2", "d1|+13035550199", "d1|+17205550123", "chat|e3"),
            merged.map { it.key },
        )
        assertTrue(merged[0].unread)
        assertTrue(merged[1].unread)
        assertFalse(merged[2].unread)
        assertFalse(merged[3].unread)
    }
}
