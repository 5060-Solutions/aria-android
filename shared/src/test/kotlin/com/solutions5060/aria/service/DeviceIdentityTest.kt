package com.solutions5060.aria.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceIdentityTest {

    @Test
    fun plainValueIsKept() {
        assertEquals("Pixel 8 Pro", DeviceIdentity.sanitize("Pixel 8 Pro"))
    }

    @Test
    fun nonAsciiBecomesASpace() {
        assertEquals("Galaxy S23 Ultra", DeviceIdentity.sanitize("Galaxy S23 Ultra"))
        assertEquals("Xiaomi 13", DeviceIdentity.sanitize("Xiaomi 小米 13"))
        assertEquals("Phone", DeviceIdentity.sanitize("Phone 📱"))
    }

    @Test
    fun parenthesesSemicolonsAndCommasBecomeSpaces() {
        assertEquals("Pixel 8 Pro", DeviceIdentity.sanitize("Pixel (8); Pro,"))
        assertEquals("a b c d", DeviceIdentity.sanitize("a(b)c;d"))
    }

    @Test
    fun controlCharactersBecomeSpaces() {
        assertEquals("Pixel 8", DeviceIdentity.sanitize("Pixel\t8\n"))
        assertEquals("a b", DeviceIdentity.sanitize("a\u0000b\u007F"))
    }

    @Test
    fun runsOfSpacesCollapseAndEndsAreTrimmed() {
        assertEquals("a b c", DeviceIdentity.sanitize("   a    b  c   "))
    }

    @Test
    fun longValueIsCutToSixtyFourCharacters() {
        val result = DeviceIdentity.sanitize("x".repeat(100))!!
        assertEquals(64, result.length)
    }

    @Test
    fun cutThatEndsInASpaceIsTrimmed() {
        val raw = "a".repeat(63) + " b"
        assertEquals("a".repeat(63), DeviceIdentity.sanitize(raw))
    }

    @Test
    fun sixtyFiveCharactersAreCut() {
        assertEquals(64, DeviceIdentity.sanitize("y".repeat(65))!!.length)
        assertEquals(64, DeviceIdentity.sanitize("y".repeat(64))!!.length)
    }

    @Test
    fun emptyResultIsNull() {
        assertNull(DeviceIdentity.sanitize(null))
        assertNull(DeviceIdentity.sanitize(""))
        assertNull(DeviceIdentity.sanitize("   "))
        assertNull(DeviceIdentity.sanitize("();,"))
        assertNull(DeviceIdentity.sanitize("小米"))
    }

    @Test
    fun pixelReadsWithItsManufacturer() {
        assertEquals("Google Pixel 8 Pro", DeviceIdentity.modelName("Google", "Pixel 8 Pro"))
    }

    @Test
    fun samsungReadsWithCapitalizedManufacturer() {
        assertEquals("Samsung SM-S918B", DeviceIdentity.modelName("samsung", "SM-S918B"))
    }

    @Test
    fun manufacturerIsNotRepeated() {
        assertEquals("HTC One", DeviceIdentity.modelName("HTC", "HTC One"))
        assertEquals("OnePlus 12", DeviceIdentity.modelName("OnePlus", "OnePlus 12"))
    }

    @Test
    fun missingPartsFallBackToTheOther() {
        assertEquals("Pixel 8", DeviceIdentity.modelName(null, "Pixel 8"))
        assertEquals("Google", DeviceIdentity.modelName("Google", ""))
        assertNull(DeviceIdentity.modelName(null, null))
    }

    @Test
    fun identityLimitsVersionToTwentyCharacters() {
        val identity = DeviceIdentity.of("Pixel 8", "1.4.2-" + "b".repeat(40))
        assertEquals(20, identity.appVersion!!.length)
        assertEquals("Pixel 8", identity.model)
    }

    @Test
    fun identityOmitsWhatIsEmpty() {
        val identity = DeviceIdentity.of("(;)", null)
        assertNull(identity.model)
        assertNull(identity.appVersion)
    }
}
