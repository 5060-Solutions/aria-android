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
        assertEquals(SealedStringStore.WriteResult.WRITTEN, sealed(store).write("+15551234567"))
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
    fun withoutAKeyALegacyValueStaysReadableAndNothingNewIsWrittenInTheClear() {
        available = null
        val store = MapStore(mutableMapOf("plain" to "legacy-history"))
        val s = sealed(store)
        assertEquals(SealedStringStore.Read.Value("legacy-history"), s.read())
        assertEquals("legacy-history", store.map["plain"])
        // A write without a key is kept in memory only: no plaintext reaches storage.
        assertEquals(SealedStringStore.WriteResult.KEPT_IN_MEMORY, s.write("newer-secret"))
        assertFalse(store.map.values.any { it.contains("newer-secret") })
        assertNull(store.map["sealed"])
        assertEquals(SealedStringStore.Read.Value("newer-secret"), s.read())
        // The key returns: the held value is sealed to storage and the clear copy goes.
        available = cipher
        assertEquals(SealedStringStore.Read.Value("newer-secret"), s.read())
        assertNull(store.map["plain"])
        assertFalse(store.map.values.any { it.contains("newer-secret") })
        assertEquals(SealedStringStore.Read.Value("newer-secret"), sealed(store).read())
    }

    @Test
    fun withNoKeyAndNothingStoredAWriteIsHeldInMemoryNotPersisted() {
        available = null
        val store = MapStore()
        val s = sealed(store)
        assertEquals(SealedStringStore.WriteResult.KEPT_IN_MEMORY, s.write("+15551234567"))
        assertTrue(store.map.isEmpty())
        assertEquals(SealedStringStore.Read.Value("+15551234567"), s.read())
    }

    @Test
    fun aLeftoverLegacyCopyBesideASealedValueIsRemovedOnRead() {
        val store = MapStore()
        sealed(store).write("current")
        store.map["plain"] = "stale-clear-copy"
        assertEquals(SealedStringStore.Read.Value("current"), sealed(store).read())
        assertNull(store.map["plain"])
    }

    @Test
    fun migrationPutsTheSealedCopyAndDropsTheLegacyOneInOneStep() {
        val calls = mutableListOf<String>()
        val store = object : StringStore {
            val map = mutableMapOf("plain" to "legacy")
            override fun get(key: String) = map[key]
            override fun put(key: String, value: String) { calls += "put"; map[key] = value }
            override fun remove(key: String) { calls += "remove"; map.remove(key) }
            override fun replace(putKey: String, value: String, removeKey: String) {
                calls += "replace"; map[putKey] = value; map.remove(removeKey)
            }
        }
        SealedStringStore(store, "sealed", "plain", "store:test") { cipher }.read()
        assertEquals(listOf("replace"), calls)
    }

    @Test
    fun aSealedValueWithNoKeyIsLockedAndNeverOverwritten() {
        val store = MapStore()
        sealed(store).write("secret")
        val before = store.map["sealed"]
        available = null
        assertEquals(SealedStringStore.Read.Locked, sealed(store).read())
        assertEquals(SealedStringStore.WriteResult.LOCKED, sealed(store).write("clobber"))
        assertEquals(before, store.map["sealed"])
    }

    @Test
    fun aValueSealedUnderAnotherKeyIsLockedNotOverwritten() {
        val store = MapStore()
        sealed(store, AtRestCipher(ByteArray(32) { 9 })).write("secret")
        val before = store.map["sealed"]
        assertEquals(SealedStringStore.Read.Locked, sealed(store).read())
        assertEquals(SealedStringStore.WriteResult.LOCKED, sealed(store).write("clobber"))
        assertEquals(before, store.map["sealed"])
    }

    @Test
    fun clearRemovesBothCopies() {
        val store = MapStore(mutableMapOf("plain" to "a", "sealed" to "b"))
        sealed(store).clear()
        assertTrue(store.map.isEmpty())
    }
}
