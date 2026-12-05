package com.solutions5060.aria.call

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyNumbersTest {
    private val original = EmergencyNumbers.coreCheck

    @After fun restore() { EmergencyNumbers.coreCheck = original }

    @Test
    fun theCoreDecidesWhenItIsLoaded() {
        EmergencyNumbers.coreCheck = { it == "42" }
        assertTrue(EmergencyNumbers.isEmergency("42"))
        assertFalse(EmergencyNumbers.isEmergency("911"))
    }

    @Test
    fun aMissingCoreFailsClosed() {
        EmergencyNumbers.coreCheck = { throw UnsatisfiedLinkError("no core") }
        for (n in listOf("911", "112", "999", "000", " 9-1-1 ", "9.1.1", "(911)", "tel:112", "sip:911@pbx.example.com", "sips:999;user=phone")) {
            assertTrue(n, EmergencyNumbers.isEmergency(n))
        }
        for (n in listOf("9111", "1000", "", "sip:alice@example.com", "+1911", "102")) {
            assertFalse(n, EmergencyNumbers.isEmergency(n))
        }
    }

    @Test
    fun normalizeStripsSchemeHostParamsAndSeparators() {
        assertEquals("911", EmergencyNumbers.normalize("sip:9 1-1@pbx.example.com;transport=tls"))
        assertEquals("112", EmergencyNumbers.normalize("TEL:112"))
        assertEquals("911", EmergencyNumbers.normalize("(9.1.1)"))
    }
}
