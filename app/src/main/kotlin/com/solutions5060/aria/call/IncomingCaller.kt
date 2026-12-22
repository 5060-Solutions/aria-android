package com.solutions5060.aria.call

import com.solutions5060.aria.R
import com.solutions5060.aria.Txt
import com.solutions5060.aria.ui.components.PhoneFormat

/** Display only. Telecom, callbacks and the engine keep the original address. */
internal class IncomingCaller(uri: String, network: String?) {
    private val address = uri.substringAfter('<').substringBefore('>').trim()
    private val host = address.substringAfter('@', "").takeWhile { it !in ";?" }
    private val user = address.replaceFirst(scheme, "").takeWhile { it !in "@;?:" }.trim()
    private fun displayPart(value: String?) = value?.substringBefore('<')?.trim()?.trim('"')?.trim()

    private val name = cleanName(network)
    val number = user.takeUnless {
        it.lowercase() in hidden || displayPart(network)?.lowercase() in hiddenNames
    }
    val formattedNumber get() = number?.let { PhoneFormat.display(it) }

    /** PBXs sometimes put a second copy of the URI in the name field. */
    fun cleanName(raw: String?): String? {
        val text = displayPart(raw) ?: return null
        if (text.lowercase() in hidden || '@' in text || scheme.containsMatchIn(text) ||
            text.equals(host, true) || text.equals(host.substringBefore(':'), true) || text == user ||
            (text.all { it.isDigit() || it in "+-. ()" } && text.filter(Char::isDigit) == user.filter(Char::isDigit))
        ) return null
        return text
    }

    fun title(contact: String? = null, company: String? = null): String {
        if (number == null) return name ?: Txt.get(R.string.caller_unknown, "Unknown")
        return cleanName(contact) ?: cleanName(company) ?: name ?: PhoneFormat.display(number)
    }

    companion object {
        private val scheme = Regex("^(sips?|tel):", RegexOption.IGNORE_CASE)
        private val hiddenNames = setOf("anonymous", "restricted", "private", "withheld", "unknown", "unknown caller", "unavailable")
        private val hidden = hiddenNames + ""

        fun receiving(line: String?) = line?.let { Txt.get(R.string.line_incoming, "On %1\$s", it) }
    }
}
