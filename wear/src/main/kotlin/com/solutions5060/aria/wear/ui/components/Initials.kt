package com.solutions5060.aria.wear.ui.components

/** Avatar initials for a caller or contact. Pure so it can be unit tested. */
object Initials {
    /**
     * Two letters from the first and last word of [name] ("Alexandra Montgomery-Smith" is "AM"),
     * one for a single word, or null when there is no usable name: blank, or only digits and
     * symbols such as a phone number. The caller then shows a person or "#" icon instead.
     * [number] is accepted so a name that merely repeats the number counts as no name.
     */
    fun of(name: String?, number: String): String? {
        val words = name.orEmpty().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val letters = words.mapNotNull { word -> word.firstOrNull { it.isLetter() } }
        if (letters.isEmpty() || name?.trim() == number.trim()) return null
        val picked = if (letters.size == 1) letters else listOf(letters.first(), letters.last())
        return picked.joinToString("") { it.uppercaseChar().toString() }
    }
}
