package com.solutions5060.aria.wear.keypad

import org.junit.Assert.assertEquals
import org.junit.Test

class KeypadTest {
    @Test fun appendsDigits() = assertEquals("12", Keypad.append("1", '2'))

    @Test fun plusOnlyFirst() {
        assertEquals("+", Keypad.append("", '+'))
        assertEquals("1", Keypad.append("1", '+'))
    }

    @Test fun stopsAtMax() = assertEquals("1".repeat(32), Keypad.append("1".repeat(32), '2'))

    @Test fun ignoresLetters() = assertEquals("1", Keypad.append("1", 'a'))

    @Test fun acceptsStarAndHash() = assertEquals("*#", Keypad.append(Keypad.append("", '*'), '#'))

    @Test fun backspaceOnEmpty() = assertEquals("", Keypad.backspace(""))

    @Test fun backspaceDropsLast() = assertEquals("12", Keypad.backspace("123"))
}
