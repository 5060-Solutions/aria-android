package com.solutions5060.aria.security

import android.content.SharedPreferences
import androidx.core.content.edit

/** A string-valued key store: a SharedPreferences in the app, a map in tests. */
interface StringStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

/** [StringStore] over [prefs]. */
class PrefsStringStore(private val prefs: SharedPreferences) : StringStore {
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String) = prefs.edit { putString(key, value) }
    override fun remove(key: String) = prefs.edit { remove(key) }
}

/**
 * One value kept sealed with [AtRestCipher] under [key], moved there from the
 * plain [legacyKey] the first time it is read with a key available.
 *
 * Never overwrites data it cannot open: with no key, or a value sealed under
 * another key, [read] says [Read.Locked] and [write] refuses, so the sealed
 * copy is not forked or clobbered. With no key and nothing sealed yet the
 * value stays in the legacy plain key and works as before until a key exists.
 */
class SealedStringStore(
    private val store: StringStore,
    private val key: String,
    private val legacyKey: String,
    private val context: String,
    private val cipher: () -> AtRestCipher?,
) {
    sealed interface Read {
        data class Value(val text: String?) : Read
        data object Locked : Read
    }

    @Synchronized
    fun read(): Read {
        val sealed = store.get(key)
        if (sealed != null) {
            val c = cipher() ?: return Read.Locked
            return try {
                Read.Value(c.openString(sealed, context))
            } catch (_: AtRestCipher.UnreadableException) {
                Read.Locked
            }
        }
        val plain = store.get(legacyKey) ?: return Read.Value(null)
        val c = cipher()
        if (c != null) {
            // Seal, check it reads back, and only then drop the clear copy.
            val s = c.sealString(plain, context)
            if (c.openString(s, context) == plain) {
                store.put(key, s)
                store.remove(legacyKey)
            }
        }
        return Read.Value(plain)
    }

    /** False when the stored value is locked and so was left alone. */
    @Synchronized
    fun write(text: String): Boolean {
        if (read() == Read.Locked) return false
        val c = cipher()
        if (c == null) {
            store.put(legacyKey, text)
        } else {
            store.put(key, c.sealString(text, context))
            store.remove(legacyKey)
        }
        return true
    }

    @Synchronized
    fun clear() {
        store.remove(key)
        store.remove(legacyKey)
    }
}
