package com.solutions5060.aria.wear.messages

import com.solutions5060.aria.messaging.DraftKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ClientMessageIdTest {
    @Test fun aUuidIsValid() {
        assertTrue(isValidClientMessageId(UUID.randomUUID().toString()))
    }

    @Test fun oneAndSixtyFourPrintableCharactersAreValid() {
        assertTrue(isValidClientMessageId("a"))
        assertTrue(isValidClientMessageId("~".repeat(64)))
        assertTrue(isValidClientMessageId("!#/-_.:"))
    }

    @Test fun emptyIsInvalid() = assertFalse(isValidClientMessageId(""))

    @Test fun sixtyFiveCharactersAreInvalid() = assertFalse(isValidClientMessageId("a".repeat(65)))

    @Test fun aSpaceIsInvalid() = assertFalse(isValidClientMessageId("ab cd"))

    @Test fun aTabIsInvalid() = assertFalse(isValidClientMessageId("ab\tcd"))

    @Test fun aNewlineIsInvalid() = assertFalse(isValidClientMessageId("abcd\n"))

    @Test fun nonAsciiIsInvalid() = assertFalse(isValidClientMessageId("café"))

    @Test fun aControlCharacterIsInvalid() = assertFalse(isValidClientMessageId("ab\u0007cd"))

    @Test fun everyIdTheWatchGeneratesIsValid() {
        val keys = DraftKeys(MemoryStore())
        val seen = HashSet<String>()
        repeat(200) { i ->
            val id = keys.currentChat("peer-$i", "text $i")
            assertTrue(id, isValidClientMessageId(id))
            seen += id
            keys.renewChat("peer-$i")
            assertTrue(isValidClientMessageId(keys.currentChat("peer-$i", "again")))
        }
        assertEquals(200, seen.size)
    }
}
