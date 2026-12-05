package com.solutions5060.aria.wear

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class WearStringsTest {
    private val res = File("src/main/res")

    private fun names(dir: String) = Regex("<string name=\"([^\"]+)\"")
        .findAll(File(res, "$dir/strings.xml").readText())
        .map { it.groupValues[1] }
        .toSet()

    @Test
    fun everyStringIsTranslated() {
        val en = names("values")
        for (l in listOf("de", "es", "fr")) assertEquals("values-$l", en, names("values-$l"))
    }

    @Test
    fun localesConfigListsTheShippedLanguages() {
        val declared = Regex("<locale android:name=\"([^\"]+)\"")
            .findAll(File(res, "xml/locales_config.xml").readText())
            .map { it.groupValues[1] }
            .toSet()
        assertEquals(setOf("en", "de", "es", "fr"), declared)
    }

    @Test
    fun englishIsAmerican() {
        val british = Regex(
            "\\b(colour|favourite|centre|cancelled|organis\\w*|recognis\\w*|licence|grey|practise|behaviour|dialled|dialling|analys(e|ed|ing))\\b",
            RegexOption.IGNORE_CASE,
        )
        assertEquals(
            emptyList<String>(),
            british.findAll(File(res, "values/strings.xml").readText()).map { it.value }.toList(),
        )
    }
}
