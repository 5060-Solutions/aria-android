package com.solutions5060.aria.events

import com.solutions5060.aria.pbx.PbxAuth
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import org.json.JSONObject

/** One connection of the event socket (`/api/v1/ws`). */
fun interface EventConnection {
    /**
     * Opens the socket with [jwt], calls [onOpen] once the PBX accepted it,
     * hands each text frame to [onText], and returns when it ends: the close
     * code the PBX sent (4001 when the session ended), the HTTP status of a
     * refused upgrade (401), or -1 when the network dropped it.
     */
    suspend fun run(jwt: String, onOpen: () -> Unit, onText: suspend (String) -> Unit): Int
}

/**
 * The event socket's reconnect loop, and when it may log in again.
 *
 * The session JWT lasts 24 h and cannot be refreshed, and `extension-login`
 * is rate-limited, so the loop reuses the saved JWT. It logs in only when the
 * saved one is missing or expired, or the PBX said the session ended (401 on
 * the upgrade, 4001 on close); any other close or failure reconnects with the
 * saved JWT. Logins are at least [MIN_LOGIN_INTERVAL_MS] apart: a PBX that
 * ends every session within seconds (it closed each socket with 4001 at its
 * first 30 s session check) once made this a login every 30 s. A failed
 * login also waits [MIN_LOGIN_INTERVAL_MS] before the next.
 *
 * Events sent while the socket was down are lost, so [onReconnect] is called
 * each time a socket opens again within one collection (not for the first):
 * whoever keeps state fed by events refetches it then.
 */
class EventStream(
    private val auth: PbxAuth,
    private val connection: EventConnection,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
    private val onReconnect: () -> Unit = {},
) {
    /** When this stream last tried to log in, kept across collections. */
    @Volatile
    private var lastLoginAt: Long? = null

    fun texts(): Flow<String> = channelFlow {
        var attempt = 0
        // Counted on OkHttp threads, one socket after another.
        val opens = AtomicInteger()
        while (isActive) {
            var wait: Long
            try {
                val jwt = usableJwt()
                val opened = clock()
                val code = connection.run(jwt, onOpen = { if (opens.getAndIncrement() > 0) onReconnect() }) { send(it) }
                if (clock() - opened >= STABLE_MS) attempt = 0
                wait = backoff(attempt++)
                if (code == 401 || code == 4001) {
                    val sinceLogin = lastLoginAt?.let { clock() - it }
                    if (sinceLogin == null || sinceLogin >= MIN_LOGIN_INTERVAL_MS) {
                        login()
                    } else {
                        // Ended again soon after a login: wait until another one is allowed.
                        log("Event socket: session ended ($code) again; waiting before logging in")
                        wait = maxOf(wait, MIN_LOGIN_INTERVAL_MS - sinceLogin)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: LoginFailed) {
                log("Event socket: login failed: ${e.cause?.javaClass?.simpleName}")
                wait = MIN_LOGIN_INTERVAL_MS
            } catch (e: Exception) {
                log("Event socket: ${e.javaClass.simpleName}")
                wait = backoff(attempt++)
            }
            delay(wait)
        }
    }

    private fun usableJwt(): String {
        val saved = auth.savedJwt()
        if (saved != null && !Jwt.expired(saved, clock())) return saved
        return login()
    }

    private fun login(): String {
        lastLoginAt = clock()
        return try {
            auth.relogin()
        } catch (e: Exception) {
            throw LoginFailed(e)
        }
    }

    private class LoginFailed(cause: Exception) : Exception(cause)

    companion object {
        val BACKOFF_MS = listOf(1_000L, 2_000L, 5_000L, 15_000L, 30_000L)

        /** A socket open this long counts as working: the backoff starts over. */
        const val STABLE_MS = 5 * 60_000L

        /** The least time between two logins: at most 3 per 15 minutes, under the PBX's 5 failures. */
        const val MIN_LOGIN_INTERVAL_MS = 5 * 60_000L

        private fun backoff(attempt: Int) = BACKOFF_MS[attempt.coerceAtMost(BACKOFF_MS.lastIndex)]
    }
}

/** What the app reads of a session JWT without verifying it. */
object Jwt {

    /** Treated as expired this long before its `exp`, for clock skew. */
    private const val SKEW_MS = 60_000L

    /** Whether [jwt]'s `exp` has passed at [nowMs]; false when it has no readable `exp` (the PBX decides). */
    fun expired(jwt: String, nowMs: Long): Boolean {
        val exp = expiresAtMs(jwt) ?: return false
        return exp - SKEW_MS <= nowMs
    }

    fun expiresAtMs(jwt: String): Long? = try {
        val payload = jwt.split('.').getOrNull(1) ?: return null
        val json = JSONObject(String(Base64.getUrlDecoder().decode(payload.trimEnd('='))))
        if (json.has("exp")) json.getLong("exp") * 1000 else null
    } catch (_: Exception) {
        null
    }
}
