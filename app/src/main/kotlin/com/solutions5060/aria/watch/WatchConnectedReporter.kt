package com.solutions5060.aria.watch

import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.service.PbxApiClient
import org.json.JSONException
import org.json.JSONObject

/** The `watch_connected` the PBX echoes on a 200: the seq it holds and, when present, its state. */
data class WatchConnectedEcho(val seq: Long, val connected: Boolean?)

/**
 * Pure rules for telling the PBX whether the paired watch is connected to this
 * phone: the `watch_connected` body and when a report is due. The PBX believes
 * a report for 120 s, so a connected watch is reported again every 30 s while this
 * process runs; if it is frozen or killed, reporting stops and the watch rings.
 */
object WatchConnectedReporter {
    const val INTERVAL_MILLIS = 30_000L
    const val MAX_AGE_SECS = 120

    /** The PBX takes a seq of 1..2^53 (the largest integer a JSON number keeps exactly). */
    const val MAX_SEQ = 1L shl 53

    /**
     * The next seq: `max(now, lastSeq + 1)`, strictly above [lastSeq] and never above
     * [MAX_SEQ]. The clamp cannot be reached in practice (2^53 ms is about 285,000 years).
     */
    fun nextSeq(nowMillis: Long, lastSeq: Long): Long = minOf(MAX_SEQ, maxOf(nowMillis, lastSeq + 1))

    /**
     * `{"watch_connected":{"device_id","connected","seq","age_secs"?}}`; nothing else, so
     * the PBX leaves the phone's network evidence alone. [seq] must be 1..[MAX_SEQ] and
     * rise with every report; the PBX ignores one that does not. [ageSecs] is only sent
     * when given and must be 0..[MAX_AGE_SECS].
     */
    fun body(deviceId: String, connected: Boolean, seq: Long, ageSecs: Int? = null): String {
        require(seq in 1..MAX_SEQ) { "seq must be 1..$MAX_SEQ" }
        require(ageSecs == null || ageSecs in 0..MAX_AGE_SECS) { "age_secs must be 0..$MAX_AGE_SECS" }
        // Written by hand: org.json does not keep the order the contract lists.
        val age = if (ageSecs != null) ",\"age_secs\":$ageSecs" else ""
        return "{\"watch_connected\":{\"device_id\":${JSONObject.quote(deviceId)},\"connected\":$connected,\"seq\":$seq$age}}"
    }

    /**
     * Whether to post now. Never without a paired watch and its PBX device id.
     * A change is reported at once; a connected watch again once [INTERVAL_MILLIS]
     * has passed since the last report; a watch never reported as connected
     * needs no "not connected" report.
     */
    fun shouldReport(
        paired: Boolean,
        deviceId: String?,
        connected: Boolean,
        lastReported: Boolean?,
        lastReportMillis: Long?,
        nowMillis: Long,
    ): Boolean {
        if (!paired || deviceId.isNullOrEmpty()) return false
        if (lastReported == null) return connected
        if (lastReported != connected) return true
        if (!connected) return false
        return lastReportMillis == null || nowMillis - lastReportMillis >= INTERVAL_MILLIS
    }

    /**
     * Posts [body] with the saved JWT only. This report never signs in again (a
     * detached login could write credentials back after a sign-out): without a
     * token, or on a 401, it fails with a 401 and the next tick tries again once
     * another feature has renewed the token. Returns the `seq` the PBX echoes in
     * `watch_connected` on its 200 (with its `connected` when given), or null when the
     * answer has no seq (or is not JSON).
     */
    suspend fun send(auth: PbxAuth, client: PbxApiClient, sipInstance: String, body: String): WatchConnectedEcho? {
        val jwt = auth.savedJwt() ?: throw PbxApiClient.HttpException(401, "No saved session")
        return parseEcho(client.reportProximityCancellable(jwt, sipInstance, body))
    }

    /** The `watch_connected` echo in a 200 answer, or null; an unparsable answer is not an error. */
    fun parseEcho(responseBody: String): WatchConnectedEcho? = try {
        val echo = JSONObject(responseBody).optJSONObject("watch_connected")
        val seq = echo?.opt("seq")
        val connected = echo?.opt("connected")
        if (seq is Number) WatchConnectedEcho(seq.toLong(), connected as? Boolean) else null
    } catch (_: JSONException) {
        null
    }
}
