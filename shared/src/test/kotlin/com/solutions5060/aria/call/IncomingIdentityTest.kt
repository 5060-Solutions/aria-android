package com.solutions5060.aria.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IncomingIdentityTest {
    @Test
    fun providerNameIsNeverShownForACallForwardedThroughAnotherHost() {
        val uri = "sip:204@192.0.2.10"
        for (host in listOf("office.ariaroute.com", "phone.example.net:5061", "pbx.example.",
            "192.0.2.9:5060", "[2001:db8::5]:5061", "trunk.example;transport=tcp")) {
            val caller = IncomingIdentity(uri, host)
            assertEquals("204", caller.title())
            assertNull(caller.cleanName(host))
            assertEquals("204", caller.title(company = host))
            assertEquals("Pat.Lee", caller.title(contact = "Pat.Lee"))
            assertEquals("Pat Lee", caller.title(company = "Pat Lee"))
        }
        assertNull(IncomingIdentity("sip:voice.tenant.example", null).title())
    }

    @Test
    fun explicitPrivacyWinsOverNamesNumbersAndMatchingContacts() {
        for (caller in listOf(
            IncomingIdentity("sip:anonymous@anonymous.invalid", "5550142"),
            IncomingIdentity("sips:Restricted@office", "Pat Lee"),
            IncomingIdentity("\"Private\" <sip:204@office>", "Pat Lee"),
            IncomingIdentity("sip:204@office", "Unknown caller"),
        )) {
            assertNull(caller.number)
            assertNull(caller.name)
            assertNull(caller.title(contact = "Pat", company = "Pat Lee"))
            assertNull(caller.cleanName("5550142"))
        }
    }

    @Test
    fun aNameOnlyCallAndPunctuationRemainReadable() {
        for (name in listOf("Dr. María Lee", "R. J.", "J.R.", "Sales 2.0", "Tech Support")) {
            assertEquals(name, IncomingIdentity("204@pbx", name).title())
            assertEquals(name, IncomingIdentity("", name).title())
        }
        assertEquals("303.555.0142", IncomingIdentity("204@pbx", "303.555.0142").name)
    }
}
