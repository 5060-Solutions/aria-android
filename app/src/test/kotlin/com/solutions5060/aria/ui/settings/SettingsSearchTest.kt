package com.solutions5060.aria.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    private val codecs = SettingsEntry(SettingsRow.CODECS, "Códecs", listOf("G.711 (PCMA)", "G.722", "Opus"))
    private val transport = SettingsEntry(SettingsRow.TRANSPORT, "Transporte SIP", listOf("TLS"))
    private val advanced = SettingsPage(SettingsGroup.ADVANCED, "Avanzado", listOf(codecs, transport))
    private val account = SettingsPage(SettingsGroup.ACCOUNT, "Cuenta", listOf(SettingsEntry(SettingsRow.SERVER, "Servidor")))
    private val menu = listOf(account, advanced)

    @Test
    fun blankQueryKeepsTheMenuInOrder() {
        assertEquals(menu.map { SettingsResult(it) }, searchSettings(menu, " \n   "))
    }

    @Test
    fun searchIgnoresAccentsCaseAndCodecPunctuation() {
        for (term in listOf("códec", "CodEcS", "g722", "G.722", "G711 pcma", "OPUS", " AvANZADO  OPus ")) {
            assertEquals(term, listOf(SettingsResult(advanced, codecs)), searchSettings(menu, term))
        }
        assertEquals(listOf(SettingsResult(advanced, transport)), searchSettings(menu, "sip tls"))
    }

    @Test
    fun titlesRankFirstAndEachDestinationOccursOnce() {
        val item = SettingsPage(SettingsGroup.CALLING, "Servidor local", emptyList())
        assertEquals(
            listOf(SettingsResult(item), SettingsResult(account, account.entries.single())),
            searchSettings(menu + item, "servidor"),
        )
        assertEquals(listOf(SettingsResult(advanced)), searchSettings(menu, "avanzado"))
    }

    @Test
    fun resultsCannotIncludeMissingRowsOrCombineUnrelatedSettings() {
        for (term in listOf("opus tls", "g711 opus", "cuenta sip", "DND", "someone@example.org")) {
            assertTrue(term, searchSettings(menu, term).isEmpty())
        }
        assertTrue(searchSettings(menu.map { it.copy(entries = emptyList()) }, "Opus").isEmpty())
    }
}
