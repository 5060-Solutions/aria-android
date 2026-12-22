package com.solutions5060.aria.watch

import com.solutions5060.aria.history.CallHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the phone tells the watch about its History's incoming calls, for the watch's Recents. */
class WatchRecentCallsTest {
    private fun entry(
        id: String,
        direction: String = "inbound",
        at: Long = 1_000L,
        uri: String = "sip:+13035550100@acme.example.com",
        missed: Boolean = false,
        rejected: Boolean = false,
        answeredElsewhere: Boolean = false,
        onAnotherCall: Boolean = false,
        duration: Int = 0,
    ) = CallHistoryEntry(
        id = id, remoteUri = uri, remoteName = "Ann", direction = direction, timestamp = at,
        durationSeconds = duration, missed = missed, rejected = rejected,
        answeredElsewhere = answeredElsewhere, onAnotherCall = onAnotherCall,
    )

    private fun build(history: List<CallHistoryEntry>) = WatchRecentCalls.from(history, "acme.example.com", "101")

    @Test fun withheldNumbersAreNeverSentToTheWatchForOutcomeMatching() {
        val hidden = entry("a").copy(remoteName = "Withheld")
        val forwarded = entry("b", uri = "sip:204@anonymous.invalid")
        assertTrue(build(listOf(hidden, forwarded)).calls.isEmpty())
    }

    @Test fun secondaryCallsAreNotPublishedToThePrimaryWatch() {
        assertTrue(build(listOf(entry("a").copy(lineId = "other"))).calls.isEmpty())
    }

    @Test fun historysLabelsAreCarried() {
        val calls = build(
            listOf(
                entry("a", answeredElsewhere = true),
                entry("b", missed = true, onAnotherCall = true),
                entry("c", rejected = true),
            ),
        ).calls
        assertEquals(
            listOf(RecentOutcome.ANSWERED_ELSEWHERE, RecentOutcome.MISSED_ON_ANOTHER_CALL, RecentOutcome.DECLINED),
            calls.map { it.outcome },
        )
    }

    /** Ordinary calls are sent without a label: the watch needs them to tell two nearby calls apart. */
    @Test fun ordinaryIncomingCallsAreSentWithoutALabel() {
        val calls = build(listOf(entry("a", missed = true), entry("b", duration = 30))).calls
        assertEquals(2, calls.size)
        assertNull(calls[0].outcome)
        assertNull(calls[1].outcome)
    }

    @Test fun outgoingCallsAreLeftOut() {
        assertEquals(emptyList<PhoneRecentCall>(), build(listOf(entry("a", direction = "outbound", duration = 5))).calls)
    }

    @Test fun eachCallCarriesItsCallerKeyAndTime() {
        val call = build(listOf(entry("a", at = 42_000L, answeredElsewhere = true))).calls.single()
        assertEquals("3035550100", call.party)
        assertEquals(42_000L, call.startedAtMillis)
    }

    @Test fun theAccountIsNamed() {
        val sent = build(emptyList())
        assertEquals("acme.example.com", sent.tenantDomain)
        assertEquals("101", sent.extension)
    }

    @Test fun onlyTheNewestCallsAreSent() {
        val history = (0 until PhoneRecentCalls.MAX_CALLS + 5).map { entry("e$it", at = 10_000L - it) }
        val calls = build(history).calls
        assertEquals(PhoneRecentCalls.MAX_CALLS, calls.size)
        assertEquals(10_000L, calls.first().startedAtMillis)
    }
}
