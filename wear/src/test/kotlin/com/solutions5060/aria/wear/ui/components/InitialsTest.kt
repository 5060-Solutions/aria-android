package com.solutions5060.aria.wear.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InitialsTest {
    @Test
    fun firstAndLastWord() {
        assertEquals("AM", Initials.of("Alexandra Montgomery-Smith", "+15551234"))
        assertEquals("JS", Initials.of("John Q Smith", "100"))
    }

    @Test
    fun singleWord() {
        assertEquals("M", Initials.of("Maria", "100"))
    }

    @Test
    fun blankIsNull() {
        assertNull(Initials.of(null, "100"))
        assertNull(Initials.of("", "100"))
        assertNull(Initials.of("  ", "100"))
    }

    @Test
    fun numberOnlyIsNull() {
        assertNull(Initials.of("+1 555 123 4567", "+15551234567"))
        assertNull(Initials.of("100", "100"))
        assertNull(Initials.of(null, "+15551234567"))
    }

    @Test
    fun skipsLeadingPunctuationAndUppercases() {
        assertEquals("OS", Initials.of("o'brien sean", "100"))
        assertEquals("AB", Initials.of("(ann) bob", "100"))
    }
}
