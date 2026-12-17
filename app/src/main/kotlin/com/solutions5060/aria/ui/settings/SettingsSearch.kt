package com.solutions5060.aria.ui.settings

import java.text.Normalizer
import java.util.Locale

/** Search only the labels for available controls. No account values or call content. */
internal data class SettingsEntry(val row: SettingsRow, val label: String, val aliases: List<String> = emptyList())
internal data class SettingsPage(val group: SettingsGroup, val title: String, val entries: List<SettingsEntry>)
internal data class SettingsResult(val page: SettingsPage, val entry: SettingsEntry? = null)

private val accents = Regex("\\p{M}+")
private val whitespace = Regex("\\s+")
private fun normalized(text: String) = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    .replace(accents, "").replace("g.", "g")

/** One result per page. A complete page-title match wins. Search terms
 * may span a page and a single control, never unrelated controls. */
internal fun searchSettings(pages: List<SettingsPage>, query: String): List<SettingsResult> {
    if (query.isBlank()) return pages.map { SettingsResult(it) }
    val words = normalized(query.trim()).split(whitespace)
    val titles = mutableListOf<SettingsResult>()
    val matches = mutableListOf<SettingsResult>()
    for (page in pages) {
        val title = normalized(page.title)
        val remaining = words.filterNot { it in title }
        if (remaining.isEmpty()) {
            titles.add(SettingsResult(page))
            continue
        }
        val entry = page.entries.firstOrNull { item ->
            val label = normalized(item.label)
            val terms = remaining.filterNot { it in label }
            terms.isEmpty() || item.aliases.any { alias ->
                val candidate = normalized(alias)
                terms.all { it in candidate }
            }
        }
        if (entry != null) matches.add(SettingsResult(page, entry))
    }
    return titles + matches
}
