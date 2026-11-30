package com.solutions5060.aria.ui

import com.solutions5060.aria.ui.components.PhoneFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class DialNumberTest {

    @Test
    fun `national number valid in the pick is dialed as E164 with the plus`() {
        assertEquals("+18004444444", PhoneFormat.dialNumber("(800) 444-4444", "US", "GB"))
        assertEquals("+442079460958", PhoneFormat.dialNumber("020 7946 0958", "GB", "US"))
    }

    @Test
    fun `no pick leaves the number to the PBX`() {
        assertEquals("8004444444", PhoneFormat.dialNumber("8004444444", null, "US"))
    }

    @Test
    fun `number invalid in the pick is dialed as typed`() {
        assertEquals("2125550100", PhoneFormat.dialNumber("2125550100", "GB", "US"))
        assertEquals("1234567", PhoneFormat.dialNumber("1234567", "US", "US"))
    }

    @Test
    fun `emergency numbers are never rewritten`() {
        for (n in listOf("911", "112", "999")) {
            for (pick in listOf("US", "GB", "DE")) {
                assertEquals("$n with $pick", n, PhoneFormat.dialNumber(n, pick, "US"))
                assertEquals("$n with $pick, pbx DE", n, PhoneFormat.dialNumber(n, pick, "DE"))
            }
        }
    }

    @Test
    fun `extensions star codes short numbers and plus numbers stay as typed`() {
        assertEquals("101", PhoneFormat.dialNumber("101", "US", "US"))
        assertEquals("123456", PhoneFormat.dialNumber("123456", "US", "US"))
        assertEquals("*972", PhoneFormat.dialNumber("*972", "US", "US"))
        assertEquals("#31#8004444444", PhoneFormat.dialNumber("#31#8004444444", "US", "US"))
        assertEquals("+442079460958", PhoneFormat.dialNumber("+442079460958", "US", "US"))
    }
}
