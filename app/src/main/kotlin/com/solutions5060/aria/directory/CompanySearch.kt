package com.solutions5060.aria.directory

import java.text.Normalizer
import java.util.Locale

/** The Company tab's two lists: people A to Z, then groups (ring groups, queues, conferences). */
data class CompanyResults(
    val people: List<DirectoryEntry> = emptyList(),
    val groups: List<DirectoryEntry> = emptyList(),
) {
    val isEmpty: Boolean get() = people.isEmpty() && groups.isEmpty()
}

/** Search over the directory: a name, extension, title, department or company number. */
object CompanySearch {

    fun search(entries: List<DirectoryEntry>, query: String): CompanyResults {
        val q = fold(query.trim())
        val digits = query.filter { it.isDigit() }
        val hits = if (q.isEmpty()) entries else entries.filter { matches(it, q, digits) }
        val byName = compareBy<DirectoryEntry> { fold(it.displayName) }.thenBy { it.number }
        return CompanyResults(
            people = hits.filter { !it.kind.isGroup }.sortedWith(byName),
            groups = hits.filter { it.kind.isGroup }.sortedWith(byName),
        )
    }

    private fun matches(e: DirectoryEntry, q: String, digits: String): Boolean {
        if (listOfNotNull(e.displayName, e.title, e.department).any { fold(it).contains(q) }) return true
        // A number typed as a number: the extension from its start, a company number anywhere in it.
        val numberLike = digits.isNotEmpty() && q.all { it.isDigit() || it in " -+()." }
        return numberLike && (e.number.startsWith(digits) || e.numbers.any { it.filter(Char::isDigit).contains(digits) })
    }

    /** Lowercase without accents, so "jose" finds "José". */
    private fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)
}
