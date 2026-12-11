package com.solutions5060.aria.wear.recents

import com.solutions5060.aria.pbx.ServerCall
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
)

object Recents {
    fun from(calls: List<ServerCall>, ownExtension: String): List<RecentCall> = calls.map { call ->
        val outgoing = when (call.direction) {
            "outbound" -> true
            "internal" -> userPart(call.fromUri) == ownExtension || call.fromNumber == ownExtension
            else -> false
        }
        val numberField = if (outgoing) call.toNumber else call.fromNumber
        val uri = if (outgoing) call.toUri else call.fromUri
        val user = userPart(uri)
        val cleaned = numberField?.let(::clean)?.ifEmpty { null }
        val dialable = (cleaned ?: user)?.takeUnless { it.equals("anonymous", ignoreCase = true) }
        RecentCall(
            id = call.id,
            name = if (outgoing) call.toName else call.fromName,
            number = cleaned ?: user ?: uri,
            dialable = dialable?.ifEmpty { null },
            direction = if (outgoing) RecentDirection.OUT else RecentDirection.IN,
            missed = !outgoing && call.answeredAt == null && call.disposition != "answered",
            startedAt = call.startedAt,
        )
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
        s = s.removePrefix("sips:").removePrefix("sip:").removePrefix("tel:")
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
