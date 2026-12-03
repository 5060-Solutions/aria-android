package com.solutions5060.aria.originate

import com.solutions5060.aria.move.MoveDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * What `GET /v1/calls/{token}/status` says: the call's [status] and, once the
 * PBX has sent its REFER and the gateway has answered it, the [refer] target
 * (`originate_refer`). The gateway keeps the field on the ended status too,
 * because the PBX hangs up right after the REFER.
 */
data class GatewayCallStatus(val status: String, val refer: OriginatePush?) {
    companion object {
        /** Throws [IllegalArgumentException] for a body that is not a status object. */
        fun parse(json: String): GatewayCallStatus {
            val obj = try {
                JSONObject(json)
            } catch (e: JSONException) {
                throw IllegalArgumentException("Unreadable status")
            }
            val refer = obj.optJSONObject("originate_refer")?.let { r ->
                // The same character rules as the push: a target that is not plain dial characters is no target.
                OriginatePush.from(mapOf(OriginatePush.KEY_ID to r.optString("id", ""), OriginatePush.KEY_TO to r.optString("to", "")))
            }
            return GatewayCallStatus(obj.optString("status", ""), refer)
        }
    }
}

/** The status poll over the gateway's REST API, with the same bearer token the core uses. */
class GatewayStatusApi(
    private val baseUrl: String,
    /** Read per request: the token can be replaced while a call is up. */
    private val token: () -> String?,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        // The bearer token must never follow a redirect.
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** Throws [IOException] for any failed poll (network, non-200, unreadable body). */
    suspend fun fetch(callToken: String): GatewayCallStatus = withContext(Dispatchers.IO) {
        val bearer = token() ?: throw IOException("No gateway token")
        val url = (baseUrl.toHttpUrlOrNull() ?: throw IOException("Bad gateway address")).newBuilder()
            .addPathSegments("v1/calls").addPathSegment(callToken).addPathSegment("status")
            .build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $bearer").get().build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Status ${resp.code}")
            try {
                GatewayCallStatus.parse(resp.body?.string().orEmpty())
            } catch (e: IllegalArgumentException) {
                throw IOException(e.message)
            }
        }
    }
}

/** Ids already dialed, so a re-poll or a relaunch can never dial one twice. */
interface HandledOriginateIds {
    /** True the first time [id] is seen, and records it; false afterwards. */
    fun markIfNew(id: String): Boolean
}

class InMemoryHandledOriginateIds(
    private val limit: Int = 50,
    initial: List<String> = emptyList(),
    /** Called with the kept ids, oldest first, after each new one. */
    private val persist: (List<String>) -> Unit = {},
) : HandledOriginateIds {
    private val ids = LinkedHashSet(initial.takeLast(limit))

    @Synchronized
    override fun markIfNew(id: String): Boolean {
        if (!ids.add(id)) return false
        while (ids.size > limit) ids.remove(ids.first())
        persist(ids.toList())
        return true
    }
}

/** How the wait for the PBX's REFER ended. */
sealed interface ReferOutcome {
    /** Place an ordinary outgoing call to exactly [to]. */
    data class Dial(val to: String) : ReferOutcome

    /** No REFER came in time, or the call ended without one: dial nothing. */
    data object NotPlaced : ReferOutcome

    /** The REFER named another id or number than the ring did: dial nothing. */
    data object Mismatch : ReferOutcome

    /** This id was already dialed. */
    data object AlreadyHandled : ReferOutcome

    /** The target is an emergency number; those are only dialed by the user on this phone. */
    data object Refused : ReferOutcome
}

/**
 * After the user answers an originate ring, follows the gateway's call status
 * until it carries `originate_refer`, then says what to dial. It dials only on
 * that field, only when its id and number equal what the ring carried, and at
 * most once per id.
 */
class OriginateReferWatcher(
    private val fetch: suspend () -> GatewayCallStatus,
    private val handled: HandledOriginateIds,
    private val pause: suspend (millis: Long) -> Unit,
    private val isEmergency: (String) -> Boolean = { false },
    private val pollMillis: Long = 500L,
    private val maxPolls: Int = 30,
) {
    suspend fun await(marker: OriginatePush): ReferOutcome {
        repeat(maxPolls) {
            val status = try {
                fetch()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (status != null) {
                val refer = status.refer
                if (refer != null) {
                    if (refer.id != marker.id || refer.to != marker.to) return ReferOutcome.Mismatch
                    if (isEmergency(refer.to)) return ReferOutcome.Refused
                    return if (handled.markIfNew(refer.id)) ReferOutcome.Dial(refer.to) else ReferOutcome.AlreadyHandled
                }
                // The PBX hangs up right after its REFER; an end with no REFER means none is coming.
                if (status.status == "ended") return ReferOutcome.NotPlaced
            }
            pause(pollMillis)
        }
        return ReferOutcome.NotPlaced
    }
}

/** The wording shown to the user who asked another device to place the call. */
object OriginateHint {
    private val PHONE = Regex("iphone|ipad|android|\\bios\\b|mobile", RegexOption.IGNORE_CASE)

    /**
     * True while the call waits on a phone that needs a tap: a mobile device
     * (named so by its label or user agent) and a status that is still pending or ringing.
     */
    fun answerOnPhone(device: MoveDevice, status: OriginateStatus?): Boolean {
        val waiting = status == null || status == OriginateStatus.PENDING || status == OriginateStatus.RINGING
        return waiting && (PHONE.containsMatchIn(device.label) || PHONE.containsMatchIn(device.userAgent.orEmpty()))
    }
}

/** [HandledOriginateIds] kept in app-private preferences, so a relaunch cannot dial an id twice. */
class PrefsHandledOriginateIds(context: android.content.Context) : HandledOriginateIds {
    private val prefs = context.applicationContext.getSharedPreferences("originate_handled", android.content.Context.MODE_PRIVATE)
    private val inner = InMemoryHandledOriginateIds(
        initial = prefs.getString("ids", "").orEmpty().split('\n').filter { it.isNotEmpty() },
        persist = { prefs.edit().putString("ids", it.joinToString("\n")).commit() },
    )

    override fun markIfNew(id: String): Boolean = inner.markIfNew(id)
}
