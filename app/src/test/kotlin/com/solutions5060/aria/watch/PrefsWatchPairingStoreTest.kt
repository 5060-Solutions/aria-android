package com.solutions5060.aria.watch

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** An in-memory SharedPreferences that records whether a write was committed synchronously. */
private class MemoryPrefs : SharedPreferences {
    val map = mutableMapOf<String, Any?>()
    var commits = 0
    var commitResult = true
    var applies = 0

    override fun getAll(): MutableMap<String, *> = map
    override fun getString(key: String, defValue: String?) = map[key] as String? ?: defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String, defValue: Int) = map[key] as Int? ?: defValue
    override fun getLong(key: String, defValue: Long) = map[key] as Long? ?: defValue
    override fun getFloat(key: String, defValue: Float) = map[key] as Float? ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = map[key] as Boolean? ?: defValue
    override fun contains(key: String) = key in map
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removed = mutableSetOf<String>()
        override fun putString(key: String, value: String?) = also { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = also { pending[key] = values }
        override fun putInt(key: String, value: Int) = also { pending[key] = value }
        override fun putLong(key: String, value: Long) = also { pending[key] = value }
        override fun putFloat(key: String, value: Float) = also { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = also { pending[key] = value }
        override fun remove(key: String) = also { removed += key }
        override fun clear() = also { map.clear() }
        override fun commit(): Boolean {
            flush()
            commits++
            return commitResult
        }
        override fun apply() {
            flush()
            applies++
        }
        private fun flush() {
            removed.forEach { map.remove(it) }
            map.putAll(pending)
        }
    }
}

class PrefsWatchPairingStoreTest {
    @Test fun theLastSeqSurvivesANewStoreOnTheSamePrefs() {
        val prefs = MemoryPrefs()
        PrefsWatchPairingStore(prefs).lastSeq = 1_700_000_000_123L
        assertEquals(1_700_000_000_123L, PrefsWatchPairingStore(prefs).lastSeq)
        assertEquals(0L, PrefsWatchPairingStore(MemoryPrefs()).lastSeq)
    }

    @Test fun theLastSeqIsWrittenSynchronouslyNotWithApply() {
        val prefs = MemoryPrefs()
        PrefsWatchPairingStore(prefs) { }.lastSeq = 5
        assertEquals(1, prefs.commits)
        assertTrue(prefs.applies == 0)
    }

    @Test fun aFailedCommitIsLoggedWithoutIds() {
        val prefs = MemoryPrefs().apply { commitResult = false }
        val logs = mutableListOf<String>()
        PrefsWatchPairingStore(prefs) { logs += it }.lastSeq = 5
        assertEquals(listOf("watch link seq not saved"), logs)
    }

    @Test fun aFailedCommitIsLoggedOncePerStreak() {
        val prefs = MemoryPrefs().apply { commitResult = false }
        val logs = mutableListOf<String>()
        val store = PrefsWatchPairingStore(prefs) { logs += it }
        store.lastSeq = 5
        store.lastSeq = 6
        assertEquals(1, logs.size)
        prefs.commitResult = true
        store.lastSeq = 7
        prefs.commitResult = false
        store.lastSeq = 8
        assertEquals(2, logs.size)
    }
}
