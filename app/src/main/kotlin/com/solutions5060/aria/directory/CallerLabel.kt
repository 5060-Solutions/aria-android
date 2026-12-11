package com.solutions5060.aria.directory

/**
 * Who a number is, in the order names win everywhere (calls, history, messages): the user's own
 * contact, then the company directory, then the name the network sent, then the number itself.
 * A directory photo is shown only when the directory named the person.
 */
object CallerLabel {

    fun name(contact: String?, company: DirectoryEntry?, network: String?, number: String): String =
        contact?.takeIf { it.isNotBlank() }
            ?: company?.displayName?.takeIf { it.isNotBlank() }
            ?: network?.takeIf { it.isNotBlank() }
            ?: number

    /** The entry whose photo goes beside the name: none when a personal contact named the number. */
    fun photoOf(contact: String?, company: DirectoryEntry?): DirectoryEntry? =
        company?.takeIf { contact.isNullOrBlank() && it.photo != null }
}
