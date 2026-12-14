package com.solutions5060.aria.wear.recents

import com.solutions5060.aria.pbx.ServerCall
import com.solutions5060.aria.watch.PhoneRecentCall
import com.solutions5060.aria.watch.PhoneRecentCalls
import com.solutions5060.aria.watch.RecentOutcome
import com.solutions5060.aria.wear.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's History labels laid over the PBX's records in the watch's Recents. */
class RecentOutcomesTest {
    private fun call(id: String, direction: String = "inbound", startedAt: String = "2026-12-01T10:00:00Z") = ServerCall(
        id = id, direction = direction,
        fromUri = if (direction == "inbound") "sip:+13035550100@pbx" else "sip:101@pbx",
        toUri = if (direction == "inbound") "sip:101@pbx" else "sip:+13035550100@pbx",
        fromNumber = if (direction == "inbound") "+13035550100" else "101", fromName = null,
        toNumber = if (direction == "inbound") "101" else "+13035550100", toName = null,
        disposition = "no_answer", startedAt = startedAt, answeredAt = null, durationSecs = 0,
    )

    @Test fun answeredElsewhereIsNotMissed() {
        val r = Recents.from(listOf(call("a")), "101", mapOf("a" to RecentOutcome.ANSWERED_ELSEWHERE)).single()
        assertEquals(RecentOutcome.ANSWERED_ELSEWHERE, r.outcome)
        assertFalse(r.missed)
    }

    @Test fun missedOnAnotherCallStaysMissed() {
        val r = Recents.from(listOf(call("a")), "101", mapOf("a" to RecentOutcome.MISSED_ON_ANOTHER_CALL)).single()
        assertTrue(r.missed)
    }

    @Test fun declinedIsNotMissed() {
        assertFalse(Recents.from(listOf(call("a")), "101", mapOf("a" to RecentOutcome.DECLINED)).single().missed)
    }

    @Test fun withoutAnOutcomeTheRecordsOwnLabelStands() {
        val r = Recents.from(listOf(call("a")), "101").single()
        assertNull(r.outcome)
        assertTrue(r.missed)
    }

    @Test fun anOutgoingRecordIsNeverRelabeled() {
        val r = Recents.from(listOf(call("a", direction = "outbound")), "101", mapOf("a" to RecentOutcome.MISSED_ON_ANOTHER_CALL)).single()
        assertNull(r.outcome)
        assertFalse(r.missed)
    }

    @Test fun missedCountFollowsThePhone() {
        val calls = listOf(
            call("a", startedAt = "2026-12-01T10:00:00Z"),
            call("b", startedAt = "2026-12-01T11:00:00Z"),
        )
        val recents = Recents.from(calls, "101", mapOf("a" to RecentOutcome.ANSWERED_ELSEWHERE))
        assertEquals(1, Recents.missedSince(recents, null))
        assertEquals("b", Recents.lastMissed(recents)?.id)
    }

    @Test fun rowsSayThePhonesWords() {
        fun kind(outcome: RecentOutcome?, missed: Boolean = false, direction: RecentDirection = RecentDirection.IN) =
            Recents.kindLabel(RecentCall("a", null, "200", "200", direction, missed, "2026-12-01T10:00:00Z", outcome))
        assertEquals(R.string.wear_recents_answered_elsewhere, kind(RecentOutcome.ANSWERED_ELSEWHERE))
        assertEquals(R.string.wear_recents_missed_on_another_call, kind(RecentOutcome.MISSED_ON_ANOTHER_CALL, missed = true))
        assertEquals(R.string.wear_recents_declined, kind(RecentOutcome.DECLINED))
        assertEquals(R.string.wear_recents_missed, kind(null, missed = true))
        assertEquals(R.string.wear_recents_incoming, kind(null))
        assertEquals(R.string.wear_recents_outgoing, kind(null, direction = RecentDirection.OUT))
    }

    // The phone's calls, for the held account only

    private val phone = PhoneRecentCalls(
        tenantDomain = "acme.example.com",
        extension = "101",
        calls = listOf(PhoneRecentCall("3035550100", java.time.Instant.parse("2026-12-01T10:00:02Z").toEpochMilli(), RecentOutcome.ANSWERED_ELSEWHERE)),
    )

    @Test fun thePhonesCallsLabelTheHeldAccountsRecords() {
        assertEquals(
            mapOf("a" to RecentOutcome.ANSWERED_ELSEWHERE),
            PhoneRecents.outcomes(listOf(call("a")), tenantDomain = "acme.example.com", extension = "101", phone = phone),
        )
    }

    @Test fun anotherAccountsCallsAreNotUsed() {
        assertTrue(PhoneRecents.outcomes(listOf(call("a")), tenantDomain = "acme.example.com", extension = "102", phone = phone).isEmpty())
        assertTrue(PhoneRecents.outcomes(listOf(call("a")), tenantDomain = "acme.example.com", extension = "101", phone = null).isEmpty())
    }
}
