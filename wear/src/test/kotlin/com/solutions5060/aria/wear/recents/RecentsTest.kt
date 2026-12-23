package com.solutions5060.aria.wear.recents

import com.solutions5060.aria.pbx.ServerCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentsTest {
    private fun call(
        direction: String = "inbound",
        fromUri: String = "",
        toUri: String = "",
        fromNumber: String? = null,
        toNumber: String? = null,
        fromName: String? = null,
        toName: String? = null,
        disposition: String = "answered",
        answeredAt: String? = "2026-12-01T10:00:05Z",
        startedAt: String = "2026-12-01T10:00:00Z",
    ) = ServerCall(
        id = "c-$startedAt", direction = direction, fromUri = fromUri, toUri = toUri,
        fromNumber = fromNumber, fromName = fromName, toNumber = toNumber, toName = toName,
        disposition = disposition, startedAt = startedAt, answeredAt = answeredAt, durationSecs = 0,
    )

    @Test fun inboundShowsCaller() {
        val r = Recents.from(listOf(call(fromNumber = "+13035550100", toNumber = "101", fromName = "Ann")), "101").single()
        assertEquals("+13035550100", r.number)
        assertEquals("+13035550100", r.dialable)
        assertEquals("Ann", r.name)
        assertEquals(RecentDirection.IN, r.direction)
    }

    @Test fun outboundShowsCallee() {
        val r = Recents.from(
            listOf(call(direction = "outbound", fromNumber = "101", toNumber = "+13035550111", toName = "Bob")),
            "101",
        ).single()
        assertEquals("+13035550111", r.number)
        assertEquals("Bob", r.name)
        assertEquals(RecentDirection.OUT, r.direction)
        assertFalse(r.missed)
    }

    @Test fun missedIsInboundWithoutAnswer() {
        val missed = call(fromNumber = "+13035550100", disposition = "no_answer", answeredAt = null)
        val answered = call(fromNumber = "+13035550100", disposition = "answered")
        val out = Recents.from(listOf(missed, answered), "101")
        assertTrue(out[0].missed)
        assertFalse(out[1].missed)
    }

    @Test fun dialableFromSipUri() {
        val ext = Recents.from(listOf(call(fromUri = "sip:101@pbx.example")), "999").single()
        assertEquals("101", ext.dialable)
        val named = Recents.from(listOf(call(fromUri = "sip:alice@pbx;transport=tls")), "999").single()
        assertEquals("alice", named.dialable)
    }

    @Test fun withheldRecordsDoNotFeedTheMissedNameOrCallback() {
        val public = call(fromUri = "sip:204@office", fromNumber = "204", fromName = "Dana")
        val privateCalls = listOf(
            public.copy(fromUri = "sip:anonymous@office"),
            public.copy(fromUri = "sip:204@anonymous.invalid"),
            public.copy(fromUri = "Restricted <sip:204@office>"),
            public.copy(fromName = "Withheld"),
            public.copy(fromNumber = "anonymous"),
        )
        for (recent in Recents.from(privateCalls, "101")) {
            assertNull(recent.name)
            assertEquals("", recent.number)
            assertNull(recent.dialable)
        }
    }

    @Test fun forwardedRecordsHideDomainsAndPreserveTheCallableUser() {
        val record = call(fromUri = "Desk <SIPS:204@192.0.2.10:5061>", fromName = "office.example")
        val recent = Recents.from(listOf(record), "101").single()
        assertNull(recent.name)
        assertEquals("204", recent.number)
        assertEquals("204", recent.dialable)
    }

    @Test fun anonymousIsNotDialable() {
        val r = Recents.from(listOf(call(fromUri = "sip:anonymous@anonymous.invalid")), "101").single()
        assertNull(r.dialable)
    }

    @Test fun internalCallShowsTheOtherParty() {
        val out = Recents.from(
            listOf(call(direction = "internal", fromUri = "sip:101@pbx", toUri = "sip:102@pbx", fromNumber = "101", toNumber = "102")),
            "101",
        ).single()
        assertEquals("102", out.number)
        assertEquals(RecentDirection.OUT, out.direction)
        val inn = Recents.from(
            listOf(call(direction = "internal", fromUri = "sip:102@pbx", toUri = "sip:101@pbx", fromNumber = "102", toNumber = "101")),
            "101",
        ).single()
        assertEquals("102", inn.number)
        assertEquals(RecentDirection.IN, inn.direction)
    }

    @Test fun missedSinceCountsOnlyNewer() {
        val calls = listOf(
            call(fromNumber = "1", disposition = "no_answer", answeredAt = null, startedAt = "2026-12-01T10:00:00Z"),
            call(fromNumber = "2", disposition = "no_answer", answeredAt = null, startedAt = "2026-12-01T12:00:00Z"),
        )
        val recents = Recents.from(calls, "101")
        assertEquals(1, Recents.missedSince(recents, "2026-12-01T11:00:00Z"))
        assertEquals(2, Recents.missedSince(recents, null))
    }

    private fun dial(fromNumber: String? = null, fromUri: String = "") =
        Recents.from(listOf(call(fromNumber = fromNumber, fromUri = fromUri)), "101").single()

    @Test fun featureCodesAreKept() {
        assertEquals("*97", dial(fromNumber = "*97").dialable)
        assertEquals("#21", dial(fromNumber = "#21").number)
        assertEquals("*97", dial(fromUri = "sip:*97@pbx").dialable)
        assertEquals("#21", dial(fromUri = "sip:#21@pbx").dialable)
    }

    @Test fun percentEscapesAreDecoded() {
        assertEquals("#21", dial(fromUri = "sip:%2321@pbx").dialable)
        assertEquals("*97", dial(fromUri = "sip:%2A97@pbx").dialable)
        assertEquals("#21", dial(fromUri = "sip:%2321@pbx").number)
    }

    @Test fun telUriIsCleanedForNumberAndDialable() {
        val r = dial(fromNumber = "tel:+13035550100;phone-context=x")
        assertEquals("+13035550100", r.number)
        assertEquals("+13035550100", r.dialable)
    }

    @Test fun displayNameAndSipsSchemeAreStripped() {
        assertEquals("alice", dial(fromUri = "\"Alice\" <sip:alice@pbx>").dialable)
        assertEquals("bob", dial(fromUri = "sips:bob@pbx").dialable)
    }

    @Test fun lastMissedIsTheNewestMissedInboundCall() {
        val calls = listOf(
            call(fromNumber = "+13035550100", fromName = "Ann", answeredAt = null, disposition = "no_answer", startedAt = "2026-12-01T09:00:00Z"),
            call(fromNumber = "+13035550101", fromName = "Bo", answeredAt = null, disposition = "no_answer", startedAt = "2026-12-01T11:00:00Z"),
            call(fromNumber = "+13035550102", fromName = "Cy", startedAt = "2026-12-01T12:00:00Z"),
        )
        assertEquals("Bo", Recents.lastMissed(Recents.from(calls, "101"))?.name)
    }

    @Test fun lastMissedIsNullWithoutMissedCalls() {
        assertNull(Recents.lastMissed(Recents.from(listOf(call(fromNumber = "+13035550100")), "101")))
    }
}
