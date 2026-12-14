package com.solutions5060.aria.watch

import com.solutions5060.aria.pbx.ServerCall
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import kotlin.math.abs

/** How the phone's History labels an incoming call where the PBX's record says no more than "missed". */
enum class RecentOutcome(val wire: String) {
    /** Picked up on another of the user's devices. */
    ANSWERED_ELSEWHERE("answered_elsewhere"),

    /** Turned away busy while the user was on another call. */
    MISSED_ON_ANOTHER_CALL("missed_on_another_call"),

    /** Declined by the user. */
    DECLINED("declined"),
    ;

    /** Whether the call counts as missed, as History shows it. */
    val missed: Boolean get() = this == MISSED_ON_ANOTHER_CALL

    companion object {
        fun fromWire(wire: String?): RecentOutcome? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * One incoming call in the phone's History: the caller as a [RecentOutcomeMatch.partyKey], when
 * it rang, and History's [outcome] (null when the PBX's record already says what History says).
 */
data class PhoneRecentCall(val party: String, val startedAtMillis: Long, val outcome: RecentOutcome?)

/**
 * The phone's incoming calls, for the watch's Recents ([WatchPaths.PHONE_RECENT_CALLS]). Every
 * incoming call is listed, labeled or not, so the watch can tell when a PBX record could be more
 * than one of them ([RecentOutcomeMatch]).
 */
data class PhoneRecentCalls(val tenantDomain: String, val extension: String, val calls: List<PhoneRecentCall>) {

    /** The calls when they belong to this account; none otherwise. */
    fun callsFor(tenantDomain: String, extension: String): List<PhoneRecentCall> =
        if (this.tenantDomain.equals(tenantDomain, ignoreCase = true) && this.extension == extension) calls else emptyList()

    fun toBytes(): ByteArray = JSONObject().apply {
        put("tenant_domain", tenantDomain)
        put("extension", extension)
        put("calls", JSONArray().apply {
            calls.forEach { call ->
                put(JSONObject().apply {
                    put("party", call.party)
                    put("at", call.startedAtMillis)
                    put("outcome", call.outcome?.wire ?: JSONObject.NULL)
                })
            }
        })
    }.toString().toByteArray(Charsets.UTF_8)

    companion object {
        /** How many of History's newest incoming calls are sent; the watch lists the PBX's 50 newest calls. */
        const val MAX_CALLS = 100

        fun fromBytes(bytes: ByteArray): PhoneRecentCalls? = try {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            val array = o.getJSONArray("calls")
            PhoneRecentCalls(
                tenantDomain = o.getString("tenant_domain"),
                extension = o.getString("extension"),
                calls = (0 until array.length()).map { i ->
                    val call = array.getJSONObject(i)
                    // An outcome this watch does not know: still a call, without a label.
                    val outcome = if (call.isNull("outcome")) null else RecentOutcome.fromWire(call.optString("outcome"))
                    PhoneRecentCall(call.getString("party"), call.getLong("at"), outcome)
                },
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Which PBX records are the phone's own calls, by the rule the phone's History merges them with
 * (same caller, both incoming, starting within [WINDOW_MS]), and only where that is certain: the
 * record has exactly one phone call near it and that call exactly one record near it. Otherwise
 * the record keeps its own label rather than risk another call's.
 */
object RecentOutcomeMatch {
    /** Two records of one call start within this much of each other. */
    const val WINDOW_MS = 90_000L

    /** The digits/user part two records are compared on: the last ten digits of a phone number, else the user part. */
    fun partyKey(uriOrNumber: String): String {
        val user = uriOrNumber.trim().removePrefix("sips:").removePrefix("sip:").removePrefix("tel:")
            .substringBefore('@').substringBefore(';')
        val digits = user.filter { it.isDigit() }
        // Compare the national part of an E.164 number with a dialed one.
        return if (digits.length >= 10) digits.takeLast(10) else user.lowercase()
    }

    /** Record id to the phone's outcome, for the records that certainly are one of [phone]'s calls with an outcome. */
    fun outcomes(calls: List<ServerCall>, ownExtension: String, phone: List<PhoneRecentCall>): Map<String, RecentOutcome> {
        val incoming = calls.mapNotNull { call ->
            if (outbound(call, ownExtension)) return@mapNotNull null
            val at = millis(call.startedAt) ?: return@mapNotNull null
            Triple(call.id, partyKey(numberOf(call.fromNumber, call.fromUri)), at)
        }
        val result = mutableMapOf<String, RecentOutcome>()
        for ((id, party, at) in incoming) {
            val near = phone.filter { it.party == party && abs(it.startedAtMillis - at) <= WINDOW_MS }
            val only = near.singleOrNull() ?: continue
            val records = incoming.count { (_, p, t) -> p == party && abs(t - only.startedAtMillis) <= WINDOW_MS }
            if (records != 1) continue
            only.outcome?.let { result[id] = it }
        }
        return result
    }

    /** Outgoing from this extension's side, as the phone's History reads a record. */
    private fun outbound(call: ServerCall, ownExtension: String): Boolean = when (call.direction) {
        "outbound" -> true
        "inbound" -> false
        else -> numberOf(call.fromNumber, call.fromUri) == ownExtension
    }

    private fun numberOf(number: String?, uri: String): String =
        number?.takeIf { it.isNotBlank() } ?: uri.removePrefix("sips:").removePrefix("sip:").substringBefore('@').substringBefore(';')

    private fun millis(rfc3339: String): Long? = try {
        OffsetDateTime.parse(rfc3339).toInstant().toEpochMilli()
    } catch (_: Exception) {
        null
    }
}
