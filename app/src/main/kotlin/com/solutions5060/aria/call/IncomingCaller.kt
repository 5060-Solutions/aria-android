package com.solutions5060.aria.call

import com.solutions5060.aria.R
import com.solutions5060.aria.Txt

/** Localized phone labels. Wear OS uses the same identity rules and its own strings. */
internal class IncomingCaller(uri: String, network: String?) {
    private val incoming = IncomingIdentity(uri, network)
    val number = incoming.number
    val formattedNumber get() = incoming.formattedNumber
    fun cleanName(raw: String?) = incoming.cleanName(raw)

    fun title(contact: String? = null, company: String? = null): String =
        incoming.title(contact, company) ?: Txt.get(R.string.caller_unknown, "Unknown")

    companion object {
        fun receiving(line: String?) = line?.let { Txt.get(R.string.line_incoming, "On %1\$s", it) }
    }
}
