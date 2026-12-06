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
    }
}

/** What a retry needs after the account is gone: the PBX, the device, and the JWT held at the time of removal. */
data class PendingRemoval(val apiUrl: String, val deviceId: String, val jwt: String) {
    fun toJson(): String = JSONObject().put("api_url", apiUrl).put("device_id", deviceId).put("jwt", jwt).toString()

    companion object {
        fun fromJson(text: String): PendingRemoval? = try {
            val json = JSONObject(text)
            val apiUrl = json.optString("api_url", "")
            val deviceId = json.optString("device_id", "")
            val jwt = json.optString("jwt", "")
            if (apiUrl.isEmpty() || deviceId.isEmpty() || jwt.isEmpty()) null else PendingRemoval(apiUrl, deviceId, jwt)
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
 * by [scheduler] until the PBX confirms. All calls block on the network.
 */
class DeviceRemovals(
    private val store: PendingRemovalStore,
    private val scheduler: RemovalScheduler,
    private val attempt: (apiUrl: String, jwt: String, deviceId: String) -> DeviceRemoval = { apiUrl, jwt, deviceId ->
        PbxApiClient(apiUrl).removeDevice(jwt, deviceId)
    },
) {
    /**
     * Saves [removal], tries once, and leaves a retry behind when the PBX could not be
     * reached. [reauth] (where an account still exists) returns a fresh JWT after a 401;
     * it is used once. Never throws.
     */
    fun request(removal: PendingRemoval, reauth: (() -> String)? = null): DeviceRemoval {
        store.save(removal)
        var current = removal
        var outcome = tryOnce(current)
        if (outcome == DeviceRemoval.UNAUTHORIZED) {
            outcome = if (reauth == null) {
                DeviceRemoval.GIVE_UP
            } else {
                try {
                    current = current.copy(jwt = reauth())
                    store.save(current)
                    tryOnce(current).let { if (it == DeviceRemoval.UNAUTHORIZED) DeviceRemoval.GIVE_UP else it }
                } catch (e: Exception) {
                    DeviceRemoval.fromFailure(e).let { if (it == DeviceRemoval.UNAUTHORIZED) DeviceRemoval.GIVE_UP else it }
                }
            }
        }
        if (outcome == DeviceRemoval.RETRY) scheduler.schedule(removal.deviceId) else store.clear(removal.deviceId)
        return outcome
    }

    /**
     * One background run for [deviceId], where [attempt] counts the earlier runs. Returns true when
     * there is nothing more to do (done, given up, or no record) and false to run again later.
     */
    fun runPending(deviceId: String, attempt: Int): Boolean {
        val removal = store.get(deviceId) ?: return true
        if (attempt >= MAX_ATTEMPTS) {
            store.clear(deviceId)
            return true
        }
        val outcome = tryOnce(removal)
        if (outcome == DeviceRemoval.RETRY) return false
        store.clear(deviceId)
        return true
    }

    private fun tryOnce(removal: PendingRemoval): DeviceRemoval = try {
        attempt(removal.apiUrl, removal.jwt, removal.deviceId)
    } catch (e: Exception) {
        DeviceRemoval.fromFailure(e)
    }

    companion object {
        /** About a day at the backoff's five-hour ceiling; after that the PBX's own expiry takes over. */
        const val MAX_ATTEMPTS = 12
    }
}
