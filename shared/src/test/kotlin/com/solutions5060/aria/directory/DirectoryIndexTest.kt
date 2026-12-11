package com.solutions5060.aria.directory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryIndexTest {

    private val people = DirectoryJson.parse(DIRECTORY_BODY).people
    private val us = DirectoryIndex(people, "US")

    @Test fun parsesEntries() {
        assertEquals(3, people.size)
        val dana = people[0]
        assertEquals("Dana Ruiz", dana.displayName)
        assertEquals("Sales Director · Sales", dana.role)
        assertEquals(DirectoryPhoto("/api/v1/me/directory/photos/e-1001", "h1"), dana.photo)
        assertNull(people[1].role)
        // Groups never carry a photo, whatever the server sent.
        assertEquals(DirectoryKind.QUEUE, people[2].kind)
        assertTrue(people[2].kind.isGroup)
        assertNull(people[2].photo)
    }

    @Test fun roundTripsThroughTheCache() {
        val snapshot = DirectoryJson.parse(DIRECTORY_BODY)
        assertEquals(snapshot, DirectoryJson.parse(DirectoryJson.toJson(snapshot)))
    }

    @Test fun matchesExtensionsExactly() {
        assertEquals("e-1001", us.match("sip:1001@pbx.example.com")?.extensionId)
        assertEquals("e-1002", us.match("1002")?.extensionId)
        assertEquals("e-6000", us.match("\"Support\" <sip:6000@pbx.example.com;transport=tls>")?.extensionId)
        assertNull(us.match("sip:100@pbx.example.com"))
        assertNull(us.match("sip:10012@pbx.example.com"))
    }

    @Test fun matchesCompanyNumbersInAnyForm() {
        assertEquals("e-1001", us.match("sip:+15552014410@pbx.example.com")?.extensionId)
        assertEquals("e-1001", us.match("tel:15552014410")?.extensionId)
        assertEquals("e-1001", us.match("(555) 201-4410")?.extensionId)
        assertEquals("e-1001", us.match("555-201-4410")?.extensionId)
        assertEquals("e-6000", us.match("+44 20 7946 0958")?.extensionId)
        assertEquals("e-6000", us.match("442079460958")?.extensionId)
    }

    @Test fun readsNationalNumbersInTheCompanysCountry() {
        val uk = DirectoryIndex(people, "GB")
        assertEquals("e-6000", uk.match("020 7946 0958")?.extensionId)
        assertNull(uk.match("555 201 4410"))
    }

    @Test fun neverMatchesStarCodesOrUnknownNumbers() {
        assertNull(us.match("*1001"))
        assertNull(us.match("+15552014411"))
        assertNull(us.match("anonymous"))
        assertNull(us.match(""))
    }

    @Test fun readsTheChangeEvent() {
        assertEquals("v2", DirectoryJson.changedEvent("""{"type":"directory.changed","version":"v2"}"""))
        assertEquals("v3", DirectoryJson.changedEvent("""{"type":"directory_changed","version":"v3"}"""))
        assertEquals("", DirectoryJson.changedEvent("""{"type":"directory.changed"}"""))
        assertNull(DirectoryJson.changedEvent("""{"type":"sms_received"}"""))
        assertNull(DirectoryJson.changedEvent("not json"))
    }

    @Test fun theWatchListsPeopleThenGroupsByName() {
        val (persons, groups) = CompanySearchWatch.split(people.reversed())
        assertEquals(listOf("Dana Ruiz", "Sam Lee"), persons.map { it.displayName })
        assertEquals(listOf("Support line"), groups.map { it.displayName })
    }
}
