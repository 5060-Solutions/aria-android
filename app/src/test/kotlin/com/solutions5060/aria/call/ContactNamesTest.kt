package com.solutions5060.aria.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uniffi.aria_mobile.CallDirection

class ContactNamesTest {
    @Test
    fun callerPrivacySurvivesConflictingPushOfferAndConnectedNames() {
        val uri = "sip:204@office"
        val announced = IncomingCaller(uri, "Pat")
        assertEquals("Pat", announced.updatedName("Dana", fillOnly = true))
        assertEquals("Dana", announced.updatedName("Dana", fillOnly = false))
        assertEquals("Private", announced.updatedName("Private", fillOnly = true))
        val hidden = IncomingCaller(uri, "Private")
        assertEquals("Private", hidden.updatedName("Dana", fillOnly = false))
        assertEquals("Private", hidden.updatedName("204", fillOnly = true))
    }

    @Test
    fun phoneNumbersAreLookedUp() {
        assertEquals("+15550100", ContactNames.lookupNumber("sip:+15550100@pbx.example.com;user=phone"))
        assertEquals("5550100", ContactNames.lookupNumber("555-0100"))
        assertEquals("101", ContactNames.lookupNumber("sip:101@pbx"))
    }

    @Test
    fun namesAndShortCodesAreNot() {
        assertNull(ContactNames.lookupNumber("sip:alice@pbx"))
        assertNull(ContactNames.lookupNumber("sip:*9@pbx"))
        assertNull(ContactNames.lookupNumber("12"))
    }

    @Test
    fun aSipAddressIsNeverTheRingingOrOngoingLabel() {
        val uri = "SIPS:1002@office.example:5061;transport=tls"
        val base = CallUiState("k", "id", uri, null, CallDirection.INBOUND, CallPhase.INCOMING)
        for (name in listOf(null, "", "1002", "sip:1002@office.example", "1002@office.example",
            "<sip:1002@office.example>", "office.example:5061", "OFFICE.EXAMPLE")) {
            val call = base.copy(remoteName = name)
            assertEquals("1002", call.displayName)
            assertEquals("1002", call.copy(phase = CallPhase.ACTIVE).displayName)
            assertEquals("Ana", call.copy(contactName = "Ana").displayName)
            assertEquals(uri, call.remoteUri)
        }
        assertEquals("Zoë", base.copy(remoteName = "\"Zoë\" <sip:1002@office.example>").displayName)
        assertEquals("Marcus", IncomingCaller(uri, "1002@office.example").title(company = "Marcus"))
        assertEquals("1002", IncomingCaller("tel:1002;phone-context=office.example", null).title())
        assertEquals("1002", IncomingCaller("\"Ann\" <sip:1002@office.example>;tag=a", null).title())
    }

    @Test
    fun withheldNumbersStayHiddenAndNamedCallersKeepTheDisplayNumber() {
        for (caller in listOf(IncomingCaller("sip:anonymous@anonymous.invalid", null),
            IncomingCaller("sip:101@office.example", "Private"),
            IncomingCaller("sip:101@office.example", "\"Withheld\" <sip:101@office.example>"),
            IncomingCaller("@office.example", null))) {
            assertEquals("Unknown", caller.title("This contact should not show"))
            assertNull(caller.formattedNumber)
        }
        val known = IncomingCaller("sip:+14155550142@office.example", "Ann")
        assertEquals("Ann", known.title())
        assertEquals("(415) 555-0142", known.formattedNumber)
        assertEquals(known.formattedNumber, IncomingCaller("+14155550142@office.example", "+1 415 555 0142").title())
    }

    @Test
    fun aCallbackDoesNotPutTheProxyOrTheNetworkNameBackOnScreen() {
        val uri = "sips:204@192.0.2.10:5061"
        val call = CallUiState("k", "id", uri, "office.example", CallDirection.OUTBOUND, CallPhase.ACTIVE)
        assertEquals(uri, call.remoteUri)
        assertEquals("204", call.displayName)
        assertEquals("Dana", call.copy(contactName = "Dana").displayName)
    }

    @Test
    fun theContactNameWinsOnScreen() {
        val base = CallUiState("k", "id", "sip:+15550100@pbx", "CALLER ID", CallDirection.INBOUND, CallPhase.INCOMING)
        assertEquals("CALLER ID", base.displayName)
        assertEquals("Ada Lovelace", base.copy(contactName = "Ada Lovelace").displayName)
        assertEquals("+15550100", base.copy(remoteName = null).displayName)
    }
}
