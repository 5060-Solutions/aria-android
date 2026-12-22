package com.solutions5060.aria.call

import com.solutions5060.aria.ui.components.PhoneFormat

/** Display only. SIP signaling and call control keep the original address. */
class IncomingIdentity(uri: String, network: String?) {
    private val address = uri.substringAfter('<').substringBefore('>').trim()
    private val host = address.substringAfter('@', "").takeWhile { it !in ";?" }
    private val party = address.replaceFirst(scheme, "")
    private val user = if ('@' !in party && isHost(party)) "" else party.takeWhile { it !in "@;?:" }.trim()
    private fun displayPart(value: String?) = value?.substringBefore('<')?.trim()?.trim('"')?.trim()

    // A private From identity wins even if a different field carries the real name or number.
    private val concealed = user.lowercase() in hiddenNames ||
        displayPart(network)?.lowercase() in hiddenNames ||
        ('<' in uri && displayPart(uri)?.lowercase() in hiddenNames)
    val name = cleanName(network)
    val number = user.takeUnless { it.isEmpty() || concealed }
    val formattedNumber get() = number?.let { PhoneFormat.display(it) }

    /** The ring, hold-return and receiving-line labels can all come from a PBX. */
    fun cleanName(raw: String?): String? = displayName(raw)?.takeUnless(::isHost)

    private fun displayName(raw: String?): String? {
        if (concealed) return null
        val text = displayPart(raw) ?: return null
        if (text.lowercase() in hidden || '@' in text || scheme.containsMatchIn(text) ||
            text.equals(host, true) || text.equals(host.substringBefore(':'), true) || text == user ||
            (text.all { it.isDigit() || it in "+-. ()" } && text.filter(Char::isDigit) == user.filter(Char::isDigit))
        ) return null
        return text
    }

    fun title(contact: String? = null, company: String? = null): String? {
        if (number == null) return name
        // A dotted name deliberately saved by the user can also look like a DNS name.
        return displayName(contact) ?: cleanName(company) ?: name ?: PhoneFormat.display(number)
    }

    companion object {
        // Forwarded calls can have a provider domain in the name and a proxy IP in the URI.
        private val networkHost = Regex(
            """(?:(?:[a-z0-9_-]+\.)+[a-z][a-z0-9-]{1,62}\.?|(?:\d{1,3}\.){3}\d{1,3}|\[[a-f0-9:]+\])(?::\d{1,5})?(?:[;?]\S*)?""",
            RegexOption.IGNORE_CASE,
        )
        private fun isHost(value: String) = value.length <= 512 && networkHost.matches(value)
        private val scheme = Regex("^(sips?|tel):", RegexOption.IGNORE_CASE)
        private val hiddenNames = setOf("anonymous", "restricted", "private", "withheld", "unknown", "unknown caller", "unavailable")
        private val hidden = hiddenNames + ""
    }
}
