package com.solutions5060.aria.pbx

import com.solutions5060.aria.service.PbxApiClient
import org.json.JSONObject
import java.io.IOException

/**
 * How one try at `POST /api/v1/devices/unregister` ended. [UNAUTHORIZED] is the only
 * answer that is not final for the caller: with an account it logs in once and tries
 * again, without one it is [GIVE_UP].
 */
enum class DeviceRemoval {
    /** The PBX removed the device (204), or no longer knows it (404). */
    DONE,

    /** Nothing changed (502, other 5xx, no network): try again later. */
    RETRY,

    /** The PBX will not take this request (other 4xx): trying again cannot help. */
    GIVE_UP,

    /** The JWT was refused (401). */
    UNAUTHORIZED,
    ;

    companion object {
        /** 408 and 429 give up with the other 4xx, as the brief says: the PBX answered, so nothing is left to wait for. */
        fun fromStatus(code: Int): DeviceRemoval = when {
            code in 200..299 || code == 404 -> DONE
            code == 401 -> UNAUTHORIZED
            code >= 500 -> RETRY
            else -> GIVE_UP
        }

        fun fromFailure(e: Exception): DeviceRemoval = when (e) {
            is PbxApiClient.HttpException -> fromStatus(e.code)
            is IOException -> RETRY
            else -> GIVE_UP
        }

        /** A loggable description of [e]: `HTTP <code>` for a PBX answer, else the class name. */
        fun describe(e: Exception): String =
            if (e is PbxApiClient.HttpException) "HTTP ${e.code}" else e.javaClass.simpleName
    }
}

/**
 * One try's outcome with what a log line may say about it: the HTTP status (`HTTP 422`) or the
 * exception class name. Never a token or an id.
 */
data class RemovalAnswer(val outcome: DeviceRemoval, val detail: String? = null)

/** Names an account without its password: the PBX, the tenant and the extension. */
object AccountId {
    fun of(apiUrl: String, tenantDomain: String, extension: String): String = "$apiUrl|$tenantDomain|$extension"
}

/**
 * What a retry needs after the account is gone: the PBX, the device, and the JWT held at the time of
 * removal. [account] (an [AccountId]) names who owns the device, so a retry only signs in again as that
 * account; null (no identity known) never signs in.
 */
data class PendingRemoval(val apiUrl: String, val deviceId: String, val jwt: String, val account: String? = null) {
    fun toJson(): String = JSONObject().put("api_url", apiUrl).put("device_id", deviceId).put("jwt", jwt)
        .apply { if (account != null) put("account", account) }.toString()

    companion object {
        fun fromJson(text: String): PendingRemoval? = try {
            val json = JSONObject(text)
            val apiUrl = json.optString("api_url", "")
            val deviceId = json.optString("device_id", "")
            val jwt = json.optString("jwt", "")
            if (apiUrl.isEmpty() || deviceId.isEmpty() || jwt.isEmpty()) {
                null
            } else {
                PendingRemoval(apiUrl, deviceId, jwt, json.optString("account", "").ifEmpty { null })
            }
        } catch (_: org.json.JSONException) {
            null
        }
    }
}

/** Where pending removals wait, one per device id. Holds a JWT, so it must be encrypted at rest. */
interface PendingRemovalStore {
    fun save(removal: PendingRemoval)

    fun get(deviceId: String): PendingRemoval?

    fun clear(deviceId: String)
}

/** Arranges for [DeviceRemovals.runPending] to run for [deviceId] later (one run at a time per device). */
fun interface RemovalScheduler {
    fun schedule(deviceId: String)
}

/**
 * Removes a device from the PBX without ever blocking a sign-out or an unpair on the
 * answer: [request] tries once, and anything not final stays in [store] and is retried
 * by [scheduler] until the PBX confirms. All calls block on the network. Every give-up is
 * logged through [log] (a status or class name only).
 */
class DeviceRemovals(
    private val store: PendingRemovalStore,
    private val scheduler: RemovalScheduler,
    private val attempt: (apiUrl: String, jwt: String, deviceId: String) -> RemovalAnswer = { apiUrl, jwt, deviceId ->
        PbxApiClient(apiUrl).removeDevice(jwt, deviceId)
    },
    /** For a background retry: a fresh JWT for [PendingRemoval] where an account still exists, else null. */
    private val reauth: (PendingRemoval) -> String? = { null },
    private val log: (String) -> Unit = {},
) {
    /**
     * Saves [removal], tries once, and leaves a retry behind when the PBX could not be
     * reached. [signInAgain] (where an account still exists) returns a fresh JWT after a 401;
     * it is used once. Never throws.
     */
    fun request(removal: PendingRemoval, signInAgain: (() -> String)? = null): DeviceRemoval {
        quietly("keep the removal") { store.save(removal) }
        val outcome = execute(removal, signInAgain)
        quietly("settle the removal") {
            if (outcome == DeviceRemoval.RETRY) scheduler.schedule(removal.deviceId) else store.clear(removal.deviceId)
        }
        return outcome
    }

    /**
     * One background run for [deviceId], where [attempt] counts the earlier runs. Returns true when
     * there is nothing more to do (done, given up, or no record) and false to run again later. A 401
     * signs in again through the provider handed to the constructor, once, where an account exists.
     */
    fun runPending(deviceId: String, attempt: Int): Boolean = try {
        val removal = store.get(deviceId)
        when {
            removal == null -> true
            attempt >= MAX_ATTEMPTS -> {
                log("Device removal given up: max attempts")
                store.clear(deviceId)
                true
            }
            else -> {
                val outcome = execute(removal) { reauth(removal) }
                if (outcome == DeviceRemoval.RETRY) {
                    false
                } else {
                    store.clear(deviceId)
                    true
                }
            }
        }
    } catch (e: Exception) {
        log("Device removal run failed: ${e.javaClass.simpleName}")
        false
    }

    /** One try, then one sign-in and one more try after a 401. Never throws. */
    private fun execute(removal: PendingRemoval, signInAgain: (() -> String?)?): DeviceRemoval {
        var answer = tryOnce(removal)
        if (answer.outcome == DeviceRemoval.UNAUTHORIZED) {
            answer = if (signInAgain == null) {
                RemovalAnswer(DeviceRemoval.GIVE_UP, answer.detail)
            } else {
                try {
                    val jwt = signInAgain()
                    if (jwt == null) {
                        RemovalAnswer(DeviceRemoval.GIVE_UP, "no account to sign in again (${answer.detail})")
                    } else {
                        val renewed = removal.copy(jwt = jwt)
                        store.save(renewed)
                        tryOnce(renewed).let {
                            if (it.outcome == DeviceRemoval.UNAUTHORIZED) RemovalAnswer(DeviceRemoval.GIVE_UP, it.detail) else it
                        }
                    }
                } catch (e: Exception) {
                    val failed = DeviceRemoval.fromFailure(e)
                    val what = if (e is PbxApiClient.HttpException) "sign-in refused (${DeviceRemoval.describe(e)})" else "sign-in failed (${DeviceRemoval.describe(e)})"
                    RemovalAnswer(if (failed == DeviceRemoval.UNAUTHORIZED) DeviceRemoval.GIVE_UP else failed, what)
                }
            }
        }
        if (answer.outcome == DeviceRemoval.GIVE_UP) log("Device removal given up: ${answer.detail ?: "unknown"}")
        return answer.outcome
    }

    private fun tryOnce(removal: PendingRemoval): RemovalAnswer = try {
        attempt(removal.apiUrl, removal.jwt, removal.deviceId)
    } catch (e: Exception) {
        RemovalAnswer(DeviceRemoval.fromFailure(e), DeviceRemoval.describe(e))
    }

    private fun quietly(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            log("Could not $what: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        /** About a day at the backoff's five-hour ceiling; after that the PBX's own expiry takes over. */
        const val MAX_ATTEMPTS = 12
    }
}
