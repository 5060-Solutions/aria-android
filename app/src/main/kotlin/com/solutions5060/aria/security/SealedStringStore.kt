package com.solutions5060.aria.security

import android.content.SharedPreferences
import androidx.core.content.edit

/** A string-valued key store: a SharedPreferences in the app, a map in tests. */
interface StringStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)

    fun removeBoth(key: String, legacyKey: String) {
        remove(key)
        remove(legacyKey)
    }

    /** Stores [value] under [putKey] and drops [removeKey] as one step where the store can. */
    fun replace(putKey: String, value: String, removeKey: String) {
        put(putKey, value)
        remove(removeKey)
    }
}

/** [StringStore] over [prefs]. */
class PrefsStringStore(private val prefs: SharedPreferences) : StringStore {
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String) = prefs.edit { putString(key, value) }
    override fun remove(key: String) = prefs.edit { remove(key) }

    // A sign-out followed by immediate process death must not leave either
    // history copy for a later launch. Use a single synchronous operation.
    override fun removeBoth(key: String, legacyKey: String) = prefs.edit(commit = true) {
        remove(key)
        remove(legacyKey)
    }

    // One synchronous commit: a crash leaves the old state or the new one, never both copies.
    override fun replace(putKey: String, value: String, removeKey: String) =
        prefs.edit(commit = true) {
            putString(putKey, value)
            remove(removeKey)
        }
}

/**
 * One value kept sealed with [AtRestCipher] under [key], moved there from the
 * plain [legacyKey] the first time it is read with a key available.
 *
 * Plaintext is never written. With no usable key (lost or unavailable) a
 * written value is held in memory only ([WriteResult.KEPT_IN_MEMORY]) and is
 * sealed to storage as soon as a key exists; if the process dies first it is
 * lost, which is the price of not leaving it in the clear. A sealed value that
 * cannot be opened (no key, or another key) is never overwritten: [read] says
 * [Read.Locked] and [write] says [WriteResult.LOCKED] and drops the new value.
 * A legacy plain value written before encryption existed stays readable until
 * a key can seal it.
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

    enum class WriteResult {
        /** Sealed into storage. */
        WRITTEN,

        /** No key yet: held in memory, to be sealed when a key exists. */
        KEPT_IN_MEMORY,

        /** The stored value cannot be opened; it was left alone and the new value dropped. */
        LOCKED,
    }

    /** A value written while there was no key. Never persisted. */
    private var pending: String? = null

    @Synchronized
    fun read(): Read {
        val sealed = store.get(key)
        if (sealed != null) {
            val c = cipher() ?: return Read.Locked
            val text = try {
                c.openString(sealed, context)
            } catch (_: AtRestCipher.UnreadableException) {
                return Read.Locked
            }
            // A crash between the two steps of an older migration left both; the sealed one wins.
            if (store.get(legacyKey) != null) store.remove(legacyKey)
            return Read.Value(text)
        }
        val held = pending
        if (held != null) {
            val c = cipher()
            if (c != null) {
                sealInto(c, held)
                pending = null
            }
            return Read.Value(held)
        }
        val plain = store.get(legacyKey) ?: return Read.Value(null)
        val c = cipher()
        if (c != null) {
            // Seal, check it reads back, and only then drop the clear copy, in one commit.
            val s = c.sealString(plain, context)
            if (c.openString(s, context) == plain) store.replace(key, s, legacyKey)
        }
        return Read.Value(plain)
    }

    @Synchronized
    fun write(text: String): WriteResult {
        val existing = store.get(key)
        val c = cipher()
        if (existing != null) {
            if (c == null) return WriteResult.LOCKED
            try {
                c.openString(existing, context)
            } catch (_: AtRestCipher.UnreadableException) {
                return WriteResult.LOCKED
            }
        }
        if (c == null) {
            pending = text
            return WriteResult.KEPT_IN_MEMORY
        }
        sealInto(c, text)
        pending = null
        return WriteResult.WRITTEN
    }

    private fun sealInto(c: AtRestCipher, text: String) {
        store.replace(key, c.sealString(text, context), legacyKey)
    }

    @Synchronized
    fun clear() {
        pending = null
        store.removeBoth(key, legacyKey)
    }
}
