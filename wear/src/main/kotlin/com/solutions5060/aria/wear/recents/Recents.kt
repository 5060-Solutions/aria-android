package com.solutions5060.aria.wear.recents

import com.solutions5060.aria.call.IncomingIdentity
import com.solutions5060.aria.pbx.ServerCall
import com.solutions5060.aria.watch.RecentOutcome
import com.solutions5060.aria.wear.R
import java.net.URLDecoder
import java.time.OffsetDateTime

enum class RecentDirection { IN, OUT }

data class RecentCall(
    val id: String,
    val name: String?,
    val number: String,
    /** What to dial back: digits with optional leading +, an extension, or a SIP user part; null when nothing dialable. */
    val dialable: String?,
    val direction: RecentDirection,
    val missed: Boolean,
    val startedAt: String,
    /** What the phone's History says about this call where it says more than the PBX's record; null to go by the record. */
    val outcome: RecentOutcome? = null,
)

object Recents {
    /**
     * The PBX's records as the watch lists them. [outcomes] (record id to the phone's outcome,
     * [PhoneRecents.outcomes]) relabels the records that are the phone's own calls; a record
     * without one keeps its own label.
     */
    fun from(calls: List<ServerCall>, ownExtension: String, outcomes: Map<String, RecentOutcome> = emptyMap()): List<RecentCall> = calls.map { call ->
        val outgoing = when (call.direction) {
            "outbound" -> true
            "internal" -> userPart(call.fromUri) == ownExtension || call.fromNumber == ownExtension
            else -> false
        }
        val numberField = if (outgoing) call.toNumber else call.fromNumber
        val uri = if (outgoing) call.toUri else call.fromUri
        val user = userPart(uri)
        val cleaned = numberField?.let(::clean)?.ifEmpty { null }
        val incoming = if (outgoing) null else IncomingIdentity.fromRecord(uri, call.fromName, cleaned ?: user)
        val number = if (incoming != null) incoming.number.orEmpty() else cleaned ?: user ?: uri
        val dialable = if (incoming != null) incoming.number
            else (cleaned ?: user)?.takeUnless { it.equals("anonymous", ignoreCase = true) }
        // Every outcome is about a call that rang the phone: an outgoing record is another call.
        val outcome = if (outgoing) null else outcomes[call.id]
        RecentCall(
            id = call.id,
            name = if (outgoing) call.toName else incoming?.name,
            number = number,
            dialable = dialable?.ifEmpty { null },
            direction = if (outgoing) RecentDirection.OUT else RecentDirection.IN,
            missed = outcome?.missed ?: (!outgoing && call.answeredAt == null && call.disposition != "answered"),
            startedAt = call.startedAt,
            outcome = outcome,
        )
    }

    /** The row's word for the call: the phone's History words for an outcome only the phone knows. */
    fun kindLabel(call: RecentCall): Int = when (call.outcome) {
        RecentOutcome.ANSWERED_ELSEWHERE -> R.string.wear_recents_answered_elsewhere
        RecentOutcome.MISSED_ON_ANOTHER_CALL -> R.string.wear_recents_missed_on_another_call
        RecentOutcome.DECLINED -> R.string.wear_recents_declined
        null -> when {
            call.missed -> R.string.wear_recents_missed
            call.direction == RecentDirection.IN -> R.string.wear_recents_incoming
            else -> R.string.wear_recents_outgoing
        }
    }

    /** Missed inbound calls that started after [sinceIso] (all when null). */
    fun missedSince(recents: List<RecentCall>, sinceIso: String?): Int =
        recents.count { it.missed && (sinceIso == null || isAfter(it.startedAt, sinceIso)) }

    /** The most recent missed inbound call, or null when there is none. */
    fun lastMissed(recents: List<RecentCall>): RecentCall? =
        recents.filter { it.missed }.maxWithOrNull(compareBy { instant(it.startedAt) })

    private fun instant(iso: String): java.time.Instant = try {
        OffsetDateTime.parse(iso).toInstant()
    } catch (_: java.time.format.DateTimeParseException) {
        java.time.Instant.EPOCH
    }

    /** The user part of a SIP or tel URI, without scheme, display name or parameters. */
    private fun userPart(uri: String): String? {
        var s = uri.trim()
        val lt = s.indexOf('<')
        if (lt >= 0) s = s.substring(lt + 1).substringBefore('>')
        if (s.substringBefore(':').lowercase() in listOf("sips", "sip", "tel")) s = s.substringAfter(':')
        s = decode(s.substringBefore('@').substringBefore(';'))
        return s.ifEmpty { null }
    }

    private fun clean(number: String): String = decode(number.trim().removePrefix("tel:").substringBefore(';'))

    /** Percent-escapes such as `%23` and `%2A` (a `#` or `*` feature code); `+` stays a plus. */
    private fun decode(s: String): String = try {
        URLDecoder.decode(s.replace("+", "%2B"), Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        s
    }

    private fun isAfter(a: String, b: String): Boolean = try {
        OffsetDateTime.parse(a).isAfter(OffsetDateTime.parse(b))
    } catch (_: java.time.format.DateTimeParseException) {
        a > b
    }
}
