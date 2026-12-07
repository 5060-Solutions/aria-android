package com.solutions5060.aria.wear.keypad

object Keypad {
    const val MAX_LENGTH = 32

    /** Accepts 0-9, `*` and `#`; `+` only as the first character (long-press 0). */
    fun append(current: String, key: Char): String {
        if (current.length >= MAX_LENGTH) return current
        val ok = key in '0'..'9' || key == '*' || key == '#' || (key == '+' && current.isEmpty())
        return if (ok) current + key else current
    }

    fun backspace(current: String): String = current.dropLast(1)
}
