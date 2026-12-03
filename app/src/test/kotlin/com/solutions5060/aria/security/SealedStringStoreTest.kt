package com.solutions5060.aria.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SealedStringStoreTest {

    private class MapStore(val map: MutableMap<String, String> = mutableMapOf()) : StringStore {
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private val cipher = AtRestCipher(ByteArray(32) { 3 })
    private var available: AtRestCipher? = cipher

    private fun sealed(store: MapStore, key: AtRestCipher? = null) =
        SealedStringStore(store, "sealed", "plain", "store:test") { key ?: available }

    @Test
    fun valuesAreStoredSealedNotInTheClear() {
        val store = MapStore()
        assertTrue(sealed(store).write("+15551234567"))
        assertFalse(store.map.values.any { it.contains("5551234567") })
        assertEquals(SealedStringStore.Read.Value("+15551234567"), sealed(store).read())
    }

    @Test
    fun nothingStoredReadsAsNull() {
        assertEquals(SealedStringStore.Read.Value(null), sealed(MapStore()).read())
    }

    @Test
    fun aPlainLegacyValueIsMigratedAndTheClearCopyRemoved() {
        val store = MapStore(mutableMapOf("plain" to "legacy-history"))
        assertEquals(SealedStringStore.Read.Value("legacy-history"), sealed(store).read())
        assertNull(store.map["plain"])
        assertEquals(SealedStringStore.Read.Value("legacy-history"), sealed(store).read())
    }

    @Test
    fun withoutAKeyALegacyValueStaysReadableAndPlain() {
        available = null
        val store = MapStore(mutableMapOf("plain" to "legacy-history"))
        assertEquals(SealedStringStore.Read.Value("legacy-history"), sealed(store).read())
        assertEquals("legacy-history", store.map["plain"])
        // A write without a key keeps working as before, in the clear, until the key is back.
        assertTrue(sealed(store).write("newer"))
        assertEquals(SealedStringStore.Read.Value("newer"), sealed(store).read())
        available = cipher
        assertEquals(SealedStringStore.Read.Value("newer"), sealed(store).read())
        assertNull(store.map["plain"])
    }

    @Test
    fun aSealedValueWithNoKeyIsLockedAndNeverOverwritten() {
        val store = MapStore()
        sealed(store).write("secret")
        val before = store.map["sealed"]
        available = null
        assertEquals(SealedStringStore.Read.Locked, sealed(store).read())
        assertFalse(sealed(store).write("clobber"))
        assertEquals(before, store.map["sealed"])
    }

    @Test
    fun aValueSealedUnderAnotherKeyIsLockedNotOverwritten() {
        val store = MapStore()
        sealed(store, AtRestCipher(ByteArray(32) { 9 })).write("secret")
        val before = store.map["sealed"]
        assertEquals(SealedStringStore.Read.Locked, sealed(store).read())
        assertFalse(sealed(store).write("clobber"))
        assertEquals(before, store.map["sealed"])
    }

    @Test
    fun clearRemovesBothCopies() {
        val store = MapStore(mutableMapOf("plain" to "a", "sealed" to "b"))
        sealed(store).clear()
        assertTrue(store.map.isEmpty())
    }
}
