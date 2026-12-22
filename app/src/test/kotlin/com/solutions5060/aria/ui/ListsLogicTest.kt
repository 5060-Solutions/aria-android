package com.solutions5060.aria.ui

import com.solutions5060.aria.history.CallHistoryEntry
import com.solutions5060.aria.ui.contacts.Contact
import com.solutions5060.aria.ui.contacts.ContactGrouping
import com.solutions5060.aria.ui.history.HistoryFilter
import com.solutions5060.aria.ui.history.HistoryGrouping
import com.solutions5060.aria.ui.voicemail.playerTime
import com.solutions5060.aria.ui.voicemail.speedLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ListsLogicTest {

    private val zone = ZoneId.of("America/Chicago")

    private fun at(y: Int, m: Int, d: Int, h: Int) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun entry(id: String, time: Long, missed: Boolean = false, uri: String = "sip:1017@x") = CallHistoryEntry(
        id = id, remoteUri = uri, remoteName = null, direction = "inbound",
        timestamp = time, durationSeconds = if (missed) 0 else 30, missed = missed,
    )

    @Test
    fun historyGroupsByLocalDayNewestFirst() {
        val entries = listOf(
            entry("a", at(2026, 11, 22, 23)),
            entry("b", at(2026, 11, 23, 9)),
            entry("c", at(2026, 11, 23, 1)),
        )
        val days = HistoryGrouping.byDay(entries, zone)
        assertEquals(listOf(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 22)), days.map { it.date })
        assertEquals(listOf("b", "c"), days[0].entries.map { it.id })
    }

    @Test
    fun missedFilterKeepsOnlyMissed() {
        val entries = listOf(entry("a", 1, missed = true), entry("b", 2))
        assertEquals(listOf("a"), HistoryGrouping.filter(entries, HistoryFilter.Missed).map { it.id })
        assertEquals(2, HistoryGrouping.filter(entries, HistoryFilter.All).size)
    }

    @Test
    fun relativeDays() {
        val today = LocalDate.of(2026, 11, 23)
        assertEquals(HistoryGrouping.RelativeDay.Today, HistoryGrouping.relativeDay(today, today))
        assertEquals(HistoryGrouping.RelativeDay.Yesterday, HistoryGrouping.relativeDay(today.minusDays(1), today))
        assertNull(HistoryGrouping.relativeDay(today.minusDays(2), today))
    }

    @Test
    fun callsWithMatchesTheSameNumber() {
        val a = entry("a", 1, uri = "sip:1017@x")
        val b = entry("b", 3, uri = "sip:1017@y")
        val c = entry("c", 2, uri = "sip:1000@x")
        val other = b.copy(id = "d", lineId = "other")
        val calls = listOf(a, b, c, other)
        assertEquals(listOf("b", "a"), HistoryGrouping.callsWith(a, calls).map { it.id })
        assertEquals(listOf(other), HistoryGrouping.callsWith(other, calls))
    }

    @Test
    fun withheldRowsDoNotResolveLocalNamesOrGroupWithAVisibleCall() {
        val known = entry("public", 100, uri = "sip:+15552014410@office.example")
        val hidden = known.copy(id = "hidden", remoteName = "Private")
        val unknown = hidden.copy(id = "another")
        val saved = listOf(known, hidden, unknown)
        assertNull(hidden.dialNumber)
        assertNull(hidden.callbackAddress)
        assertEquals("Unknown", com.solutions5060.aria.ui.history.nameFor(hidden, contacts))
        assertEquals("Amelia Chen", com.solutions5060.aria.ui.history.nameFor(known, contacts))
        assertEquals(listOf(hidden), HistoryGrouping.callsWith(hidden, saved))
        assertEquals(listOf(known), HistoryGrouping.callsWith(known, saved))
    }

    @Test
    fun historyAndDetailsUseTheSamePublicNumberAndHideForwardingHosts() {
        val forwarded = entry("public", 100, uri = "SIPS:204@192.0.2.10:5061;transport=tls")
            .copy(remoteName = "office.example")
        assertEquals("204", forwarded.dialNumber)
        assertEquals("204", forwarded.displayName)
        assertEquals("204", com.solutions5060.aria.ui.history.nameFor(forwarded, contacts))
        assertNull(forwarded.copy(remoteName = "Withheld").dialNumber)
        assertNull(forwarded.copy(remoteUri = "anonymous@office.example", remoteName = "204").dialNumber)
    }

    @Test
    fun callbacksStayOnTheReceivingAccountEvenWhenTheDialerUsesAnotherLine() {
        val record = entry("a", 1, uri = "Desk <SIPS:204@OFFICE.EXAMPLE:5061;transport=tls?Subject=a>")
        assertNull(record.callbackLine("sales"))
        assertEquals("support", record.copy(lineId = "support").callbackLine("sales"))
        assertEquals("sales", record.copy(direction = "outbound").callbackLine("sales"))
        assertEquals("sips:204@office.example:5061", record.callbackAddress)
        assertEquals("sip:204@elsewhere.example", record.copy(remoteUri = "204@elsewhere.example").callbackAddress)
        assertEquals("204", record.copy(remoteUri = "sip:204").callbackAddress)
        assertNull(record.copy(remoteUri = "sip:204@office.example\r\nInjected: x").callbackAddress)
        assertNull(record.copy(remoteName = "Private").callbackAddress)
    }

    @Test
    fun aSecureCallbackDoesNotPickUpASecondDomain() {
        val uri = "sips:204@office.example:5061"
        assertEquals(uri, com.solutions5060.aria.call.CallStateMapping.dialAddress(uri, "sales.example"))
        assertEquals("sip:204@sales.example", com.solutions5060.aria.call.CallStateMapping.dialAddress("204", "sales.example"))
    }

    private val contacts = listOf(
        Contact("Zoë Müller", "+1 555 000 1111", "Mobile", contactId = 3),
        Contact("Amelia Chen", "+1 (555) 201-4410", "Mobile", starred = true, contactId = 1),
        Contact("Amelia Chen", "+1 (555) 201-4499", "Work", contactId = 1),
        Contact("123 Pizza", "+1 555 999 0000", contactId = 4),
    )

    @Test
    fun peopleGroupNumbersByContactAndSortByName() {
        val people = ContactGrouping.people(contacts)
        assertEquals(listOf("123 Pizza", "Amelia Chen", "Zoë Müller"), people.map { it.name })
        assertEquals(2, people.first { it.name == "Amelia Chen" }.numbers.size)
        assertTrue(people.first { it.name == "Amelia Chen" }.starred)
    }

    @Test
    fun searchIgnoresAccentsAndFormatting() {
        val people = ContactGrouping.people(contacts)
        assertEquals(listOf("Zoë Müller"), ContactGrouping.search(people, "zoe mull").map { it.name })
        assertEquals(listOf("Amelia Chen"), ContactGrouping.search(people, "2014499").map { it.name })
        assertEquals(people, ContactGrouping.search(people, "  "))
    }

    @Test
    fun lettersPutNonLettersLast() {
        val people = ContactGrouping.people(contacts)
        assertEquals(listOf("A", "Z", "#"), ContactGrouping.byLetter(people).map { it.first })
        assertEquals("Z", ContactGrouping.letterOf("Ženja").let { if (it == "Z") "Z" else it })
    }

    @Test
    fun playerLabels() {
        assertEquals("1×", speedLabel(1f))
        assertEquals("1.5×", speedLabel(1.5f))
        assertEquals("2×", speedLabel(2f))
        assertEquals("0:38", playerTime(38_400))
        assertEquals("1:12", playerTime(72_000))
    }
}
