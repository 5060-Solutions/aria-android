package com.solutions5060.aria.watch

import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.service.PbxApiClient
import org.json.JSONObject

/**
 * Pure rules for telling the PBX whether the paired watch is connected to this
 * phone: the `watch_connected` body and when a report is due. The PBX believes
 * a report for 120 s, so a connected watch is reported again every 30 s while this
 * process runs; if it is frozen or killed, reporting stops and the watch rings.
 */
object WatchConnectedReporter {
    const val INTERVAL_MILLIS = 30_000L
    const val MAX_AGE_SECS = 120

    /**
     * `{"watch_connected":{"device_id","connected","age_secs"?}}`; nothing else, so the
     * PBX leaves the phone's network evidence alone. [ageSecs] is only sent when
     * given and must be 0..[MAX_AGE_SECS].
     */
    fun body(deviceId: String, connected: Boolean, ageSecs: Int? = null): String {
        require(ageSecs == null || ageSecs in 0..MAX_AGE_SECS) { "age_secs must be 0..$MAX_AGE_SECS" }
        // Written by hand: org.json does not keep the order the contract lists.
        val age = if (ageSecs != null) ",\"age_secs\":$ageSecs" else ""
        return "{\"watch_connected\":{\"device_id\":${JSONObject.quote(deviceId)},\"connected\":$connected$age}}"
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
     * another feature has renewed the token.
     */
    suspend fun send(auth: PbxAuth, client: PbxApiClient, sipInstance: String, body: String) {
        val jwt = auth.savedJwt() ?: throw PbxApiClient.HttpException(401, "No saved session")
        client.reportProximityCancellable(jwt, sipInstance, body)
    }
}
