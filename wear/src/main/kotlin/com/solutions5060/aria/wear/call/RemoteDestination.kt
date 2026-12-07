package com.solutions5060.aria.wear.call

/** What the PBX accepts as the destination of a call placed from another device. */
object RemoteDestination {
    val PATTERN: Regex = Regex("^\\+?[0-9]{1,32}$")

    /** Strips spaces, dashes, dots, parentheses and a tel: prefix; null when what is left is not PATTERN. */
    fun normalize(input: String): String? {
        var s = input.trim()
        if (s.startsWith("tel:", ignoreCase = true)) s = s.substring(4)
        s = s.filterNot { it == ' ' || it == '-' || it == '.' || it == '(' || it == ')' }
        return s.takeIf { PATTERN.matches(it) }
    }
}
