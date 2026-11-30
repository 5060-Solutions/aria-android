package com.solutions5060.aria.ui

import com.solutions5060.aria.ui.components.CountryFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CountryFlagsTest {

    @Test
    fun `flag is the regional indicator pair`() {
        assertEquals("🇺🇸", CountryFlags.flag("US"))
        assertEquals("🇬🇧", CountryFlags.flag("gb"))
        assertEquals("🇯🇵", CountryFlags.flag(" JP "))
    }

    @Test
    fun `flag is empty for anything that is not a region code`() {
        assertEquals("", CountryFlags.flag(null))
        assertEquals("", CountryFlags.flag(""))
        assertEquals("", CountryFlags.flag("USA"))
        assertEquals("", CountryFlags.flag("1A"))
    }

    @Test
    fun `calling codes`() {
        assertEquals("1", CountryFlags.callingCode("US"))
        assertEquals("44", CountryFlags.callingCode("gb"))
        assertNull(CountryFlags.callingCode("ZZ"))
    }

    @Test
    fun `popular countries come first then the rest by name`() {
        val all = CountryFlags.all(Locale.ENGLISH)
        assertEquals(CountryFlags.popular, all.take(CountryFlags.popular.size))
        assertEquals(all.size, all.toSet().size)
        assertTrue("NZ" in all)
        val rest = all.drop(CountryFlags.popular.size).map { CountryFlags.name(it, Locale.ENGLISH) }
        assertEquals(rest.sortedBy { it }, rest)
    }

    @Test
    fun `search by name, code and calling code`() {
        assertTrue(CountryFlags.matches("DE", "germ", Locale.ENGLISH))
        assertTrue(CountryFlags.matches("DE", "de", Locale.ENGLISH))
        assertTrue(CountryFlags.matches("GB", "+44", Locale.ENGLISH))
        assertTrue(CountryFlags.matches("GB", "", Locale.ENGLISH))
        assertTrue(!CountryFlags.matches("GB", "fra", Locale.ENGLISH))
    }

    @Test
    fun `typed plus number takes its country from the calling code`() {
        assertEquals("GB", CountryFlags.forTyped("+442079460958", "US"))
        assertEquals("GB", CountryFlags.forTyped("+44", "US"))
        assertEquals("DE", CountryFlags.forTyped("+49", "US"))
        assertEquals("US", CountryFlags.forTyped("+1", "GB"))
    }

    @Test
    fun `typed national number takes the default country`() {
        assertEquals("US", CountryFlags.forTyped("8004444444", "US"))
        assertEquals("GB", CountryFlags.forTyped("02079460958", "GB"))
        assertEquals("GB", CountryFlags.forTyped("", "GB"))
        assertEquals("GB", CountryFlags.forTyped("101", "GB"))
        assertEquals("GB", CountryFlags.forTyped("*97", "GB"))
    }

    @Test
    fun `list number has a country only when it is valid`() {
        assertEquals("GB", CountryFlags.forNumber("+442079460958", "US"))
        assertEquals("US", CountryFlags.forNumber("8004444444", "US"))
        assertEquals("FR", CountryFlags.forNumber("+33142685300", "US"))
        assertNull(CountryFlags.forNumber("101", "US"))
        assertNull(CountryFlags.forNumber("*972", "US"))
        assertNull(CountryFlags.forNumber("Alice", "US"))
        assertNull(CountryFlags.forNumber("1234567", "US"))
    }

    @Test
    fun `non-geographic codes have no country`() {
        assertEquals("GB", CountryFlags.forTyped("+800", "GB"))
        assertEquals("US", CountryFlags.forTyped("+882", "US"))
        assertEquals("GB", CountryFlags.forTyped("+80012345678", "GB"))
        assertNull(CountryFlags.forNumber("+80012345678", "US"))
        assertNull(CountryFlags.forNumber("+88213456789", "US"))
    }
}
