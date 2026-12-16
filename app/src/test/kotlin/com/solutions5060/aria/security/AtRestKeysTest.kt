package com.solutions5060.aria.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AtRestKeysTest {

    private class FakeStorage(var key: String? = null, var marker: Boolean = false, var failing: Boolean = false) : AtRestKeyStorage {
        var writes = 0
        var dropWrites = false
        override fun readKey(): String? = if (failing) throw IllegalStateException("keystore down") else key
        override fun writeKey(value: String) {
            writes++
            if (!dropWrites) key = value
        }
        override fun markerExists() = marker
        override fun writeMarker() { marker = true }
    }

    @Test
    fun theKeyIsCreatedOnceAndReused() {
        val storage = FakeStorage()
        val keys = AtRestKeys(storage)
        val sealed = keys.cipherOrNull()!!.sealString("hello", "store:x")
        assertEquals("hello", keys.cipherOrNull()!!.openString(sealed, "store:x"))
        assertEquals(1, storage.writes)
        assertTrue(storage.marker)
    }

    @Test
    fun anUnstoredKeyNeverSealsHistoryOrMarksItselfAsCreated() {
        val storage = FakeStorage().also { it.dropWrites = true }
        assertEquals(AtRestKeyState.UNAVAILABLE, AtRestKeys(storage).state())
        assertEquals(false, storage.marker)
        assertNull(storage.key)
        storage.dropWrites = false
        val ciphertext = AtRestKeys(storage).cipherOrNull()!!.sealString("entry", "history")
        assertEquals("entry", AtRestKeys(storage).cipherOrNull()!!.openString(ciphertext, "history"))
        assertTrue(storage.marker)
        assertEquals(2, storage.writes)
    }

    @Test
    fun aLostKeyIsNeverReplaced() {
        // The marker says a key existed; the store is empty: a new key would orphan sealed data.
        val storage = FakeStorage(marker = true)
        val keys = AtRestKeys(storage)
        assertEquals(AtRestKeyState.LOST, keys.state())
        assertNull(keys.cipherOrNull())
        assertEquals(0, storage.writes)
        assertNull(storage.key)
    }

    @Test
    fun aDamagedKeyCountsAsLostNotRegenerated() {
        assertEquals(AtRestKeyState.LOST, AtRestKeys(FakeStorage(key = "not-base64!!", marker = true)).state())
        val short = FakeStorage(key = java.util.Base64.getEncoder().encodeToString(ByteArray(8)), marker = true)
        assertEquals(AtRestKeyState.LOST, AtRestKeys(short).state())
        assertEquals(0, short.writes)
    }

    @Test
    fun anUnreachableKeystoreIsNotLoss() {
        val keys = AtRestKeys(FakeStorage(failing = true))
        assertEquals(AtRestKeyState.UNAVAILABLE, keys.state())
        assertNull(keys.cipherOrNull())
    }

    @Test
    fun aCrashBetweenKeyAndMarkerJustReusesTheKey() {
        val storage = FakeStorage(key = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 1 }), marker = false)
        assertNotNull(AtRestKeys(storage).cipherOrNull())
        assertEquals(0, storage.writes)
    }
}
