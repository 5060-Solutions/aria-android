package com.solutions5060.aria.security

import android.content.Context
import java.security.SecureRandom
import java.util.Base64

/** Where the at-rest key and the "a key was once made" marker live; faked in tests. */
interface AtRestKeyStorage {
    /** The stored key (base64) or null. */
    fun readKey(): String?

    fun writeKey(value: String)

    /** Whether a key was ever created on this install. Survives the key itself going missing. */
    fun markerExists(): Boolean

    fun writeMarker()
}

/** Why there is, or is not, a key. */
enum class AtRestKeyState { READY, LOST, UNAVAILABLE }

/**
 * The one key for [AtRestCipher], 32 random bytes created on first use.
 *
 * It lives in [SecurePrefs] (an Android keystore-backed store), next to the
 * SIP password, so it is useless off this device. A plain marker records that
 * a key was ever made. An empty store with the marker set means the key was
 * lost (the keystore entry was wiped, a bad restore, a reset secure store): a
 * new key is then NOT made, because it would orphan everything the old one
 * sealed. Callers leave files and entries alone in that case.
 *
 * Sign-out clears both the secure store and `aria_prefs` (where the marker
 * lives), so the next account starts with a fresh key.
 */
class AtRestKeys(private val storage: AtRestKeyStorage, private val random: SecureRandom = SecureRandom()) {

    sealed interface Result {
        class Ready(val cipher: AtRestCipher) : Result
        data object Lost : Result
        data class Unavailable(val cause: String) : Result
    }

    @Synchronized
    fun obtain(): Result {
        return try {
            val stored = storage.readKey()
            if (stored != null) {
                val bytes = try {
                    Base64.getDecoder().decode(stored)
                } catch (_: IllegalArgumentException) {
                    null
                }
                // Damaged: lost, not an excuse to mint a second key.
                return if (bytes != null && bytes.size == AtRestCipher.KEY_SIZE) Result.Ready(AtRestCipher(bytes)) else Result.Lost
            }
            if (storage.markerExists()) return Result.Lost
            val fresh = ByteArray(AtRestCipher.KEY_SIZE).also(random::nextBytes)
            val encoded = Base64.getEncoder().encodeToString(fresh)
            storage.writeKey(encoded)
            // A dropped write must not mark a key as created or seal history
            // under a key the store cannot return on the next read.
            check(storage.readKey() == encoded) { "At-rest key write did not persist" }
            // After the key, so a crash in between just reuses the key next time.
            storage.writeMarker()
            Result.Ready(AtRestCipher(fresh))
        } catch (e: Exception) {
            Result.Unavailable(e.javaClass.simpleName)
        }
    }

    /** The cipher, or null when there is no usable key (callers keep data as it is). */
    fun cipherOrNull(): AtRestCipher? = (obtain() as? Result.Ready)?.cipher

    fun state(): AtRestKeyState = when (obtain()) {
        is Result.Ready -> AtRestKeyState.READY
        Result.Lost -> AtRestKeyState.LOST
        is Result.Unavailable -> AtRestKeyState.UNAVAILABLE
    }

    companion object {
        private const val KEY_NAME = "at_rest_key"
        private const val MARKER_PREFS = "aria_prefs"
        private const val MARKER_KEY = "at_rest_key_created"

        @Volatile
        private var shared: AtRestKeys? = null

        /** The app-wide instance over [SecurePrefs]. */
        fun get(context: Context): AtRestKeys = shared ?: synchronized(this) {
            shared ?: AtRestKeys(AndroidStorage(context.applicationContext)).also { shared = it }
        }
    }

    private class AndroidStorage(private val context: Context) : AtRestKeyStorage {
        private val prefs get() = context.getSharedPreferences(MARKER_PREFS, Context.MODE_PRIVATE)
        override fun readKey(): String? = SecurePrefs.getString(context, KEY_NAME, null)
        // These are two different preference files. Asynchronous apply() can
        // leave the marker on disk while the key is only in process memory.
        override fun writeKey(value: String) {
            check(SecurePrefs.get(context).edit().putString(KEY_NAME, value).commit()) {
                "Unable to persist the at-rest key"
            }
        }
        override fun markerExists(): Boolean = prefs.getBoolean(MARKER_KEY, false)

        // commit(): the marker must be on disk before the key can be relied on.
        override fun writeMarker() {
            check(prefs.edit().putBoolean(MARKER_KEY, true).commit()) {
                "Unable to persist the at-rest key marker"
            }
        }
    }
}
