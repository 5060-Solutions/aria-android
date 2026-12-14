package com.solutions5060.aria.watch

import com.solutions5060.aria.pbx.ServerCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's incoming calls, matched to the PBX's records on the watch so its Recents says what
 * the phone's History says. A record is only relabeled when the match is certain.
 */
class PhoneRecentCallsTest {
    private val t0 = 1_765_000_000_000L

    private fun iso(millis: Long) = java.time.Instant.ofEpochMilli(millis).toString()

    private fun cdr(
        id: String,
        at: Long,
        from: String = "+13035550100",
        direction: String = "inbound",
        disposition: String = "no_answer",
    ) = ServerCall(
        id = id, direction = direction, fromUri = "sip:$from@pbx", toUri = "sip:101@pbx",
        fromNumber = from, fromName = null, toNumber = "101", toName = null,
        disposition = disposition, startedAt = iso(at), answeredAt = null, durationSecs = 0,
    )

    private fun phone(at: Long, outcome: RecentOutcome?, party: String = "sip:+13035550100@acme.example.com") =
        PhoneRecentCall(RecentOutcomeMatch.partyKey(party), at, outcome)

    private fun match(cdrs: List<ServerCall>, calls: List<PhoneRecentCall>) =
        RecentOutcomeMatch.outcomes(cdrs, ownExtension = "101", phone = calls)

    @Test fun theSameCallTakesThePhonesOutcome() {
        val result = match(listOf(cdr("a", t0 + 2_000)), listOf(phone(t0, RecentOutcome.ANSWERED_ELSEWHERE)))
        assertEquals(mapOf("a" to RecentOutcome.ANSWERED_ELSEWHERE), result)
    }

    @Test fun everyOutcomeIsCarried() {
        val cdrs = listOf(cdr("a", t0), cdr("b", t0 + 600_000, from = "200"), cdr("c", t0 + 1_200_000, from = "300"))
        val calls = listOf(
            phone(t0, RecentOutcome.ANSWERED_ELSEWHERE),
            phone(t0 + 600_000, RecentOutcome.MISSED_ON_ANOTHER_CALL, party = "sip:200@acme.example.com"),
            phone(t0 + 1_200_000, RecentOutcome.DECLINED, party = "sip:300@acme.example.com"),
        )
        assertEquals(
            mapOf("a" to RecentOutcome.ANSWERED_ELSEWHERE, "b" to RecentOutcome.MISSED_ON_ANOTHER_CALL, "c" to RecentOutcome.DECLINED),
            match(cdrs, calls),
        )
    }

    @Test fun aPhoneCallWithNothingToAddLeavesTheRecord() {
        assertTrue(match(listOf(cdr("a", t0)), listOf(phone(t0, null))).isEmpty())
    }

    @Test fun anotherCallerIsNotTheSameCall() {
        val result = match(listOf(cdr("a", t0, from = "+13035550199")), listOf(phone(t0, RecentOutcome.ANSWERED_ELSEWHERE)))
        assertTrue(result.isEmpty())
    }

    @Test fun aCallOutsideTheWindowIsNotTheSameCall() {
        val far = t0 + RecentOutcomeMatch.WINDOW_MS + 1
        assertTrue(match(listOf(cdr("a", far)), listOf(phone(t0, RecentOutcome.ANSWERED_ELSEWHERE))).isEmpty())
    }

    @Test fun aNationalAndAnE164NumberAreTheSameCaller() {
        val result = match(
            listOf(cdr("a", t0, from = "3035550100")),
            listOf(phone(t0, RecentOutcome.ANSWERED_ELSEWHERE, party = "sip:+13035550100@acme.example.com")),
        )
        assertEquals(mapOf("a" to RecentOutcome.ANSWERED_ELSEWHERE), result)
    }

    /** Two rings from one caller close together: which one the phone means is a guess, so neither is relabeled. */
    @Test fun twoRecordsNearOnePhoneCallAreLeftAlone() {
        val result = match(listOf(cdr("a", t0), cdr("b", t0 + 30_000)), listOf(phone(t0 + 10_000, RecentOutcome.ANSWERED_ELSEWHERE)))
        assertTrue(result.isEmpty())
    }

    @Test fun twoPhoneCallsNearOneRecordAreLeftAlone() {
        val result = match(
            listOf(cdr("a", t0)),
            listOf(phone(t0 - 20_000, RecentOutcome.ANSWERED_ELSEWHERE), phone(t0 + 20_000, null)),
        )
        assertTrue(result.isEmpty())
    }

    /** A record the PBX lists as outgoing is never one of the phone's incoming calls. */
    @Test fun anOutgoingRecordIsNeverMatched() {
        val outgoing = ServerCall(
            id = "a", direction = "outbound", fromUri = "sip:101@pbx", toUri = "sip:+13035550100@pbx",
            fromNumber = "101", fromName = null, toNumber = "+13035550100", toName = null,
            disposition = "no_answer", startedAt = iso(t0), answeredAt = null, durationSecs = 0,
        )
        assertTrue(match(listOf(outgoing), listOf(phone(t0, RecentOutcome.DECLINED))).isEmpty())
    }

    @Test fun aRecordWithoutATimeIsNeverMatched() {
        val broken = cdr("a", t0).copy(startedAt = "not a time")
        assertTrue(match(listOf(broken), listOf(phone(t0, RecentOutcome.DECLINED))).isEmpty())
    }

    // Wire format

    private val sample = PhoneRecentCalls(
        tenantDomain = "acme.example.com",
        extension = "101",
        calls = listOf(phone(t0, RecentOutcome.ANSWERED_ELSEWHERE), phone(t0 + 1, null)),
    )

    @Test fun roundTrips() {
        assertEquals(sample, PhoneRecentCalls.fromBytes(sample.toBytes()))
    }

    @Test fun brokenBytesAreNull() {
        assertNull(PhoneRecentCalls.fromBytes("not json".toByteArray()))
        assertNull(PhoneRecentCalls.fromBytes(ByteArray(0)))
    }

    /** A newer phone's outcome this watch does not know still counts as a call there: it keeps the record's label. */
    @Test fun anUnknownOutcomeKeepsTheCallWithoutALabel() {
        val json = """{"tenant_domain":"acme.example.com","extension":"101",
            "calls":[{"party":"3035550100","at":$t0,"outcome":"something_new"}]}"""
        val decoded = PhoneRecentCalls.fromBytes(json.toByteArray())!!
        assertEquals(listOf(PhoneRecentCall("3035550100", t0, null)), decoded.calls)
    }

    @Test fun callsApplyOnlyToTheSameAccount() {
        assertEquals(sample.calls, sample.callsFor("ACME.example.com", "101"))
        assertTrue(sample.callsFor("acme.example.com", "102").isEmpty())
        assertTrue(sample.callsFor("other.example.com", "101").isEmpty())
    }

    @Test fun thePathSitsUnderTheAriaPrefix() {
        assertEquals("/aria/recent-calls", WatchPaths.PHONE_RECENT_CALLS)
    }
}
