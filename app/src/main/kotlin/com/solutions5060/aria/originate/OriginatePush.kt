package com.solutions5060.aria.originate

/**
 * An FCM call push that is the PBX ringing this device so the user can place
 * a call from it: `originateId` and `originateTo`. The call rings as "Your
 * call to <to>" and is answered by the user, never automatically. It is only
 * the marker the ring carried: the app dials [to] when, and only when, the
 * gateway's call status reports the PBX's REFER for this same id and number
 * (see [OriginateReferWatcher]).
 */
data class OriginatePush(val id: String, val to: String) {

    companion object {
        const val KEY_ID = "originateId"
        const val KEY_TO = "originateTo"

        /** The longest destination accepted; real numbers are far shorter. */
        const val MAX_TO_LENGTH = 32

        /**
         * Both fields, with a destination of dial characters only (digits,
         * `*`, `#`, a leading `+`). Anything else is not an originate push,
         * and rings as the ordinary call it also is.
         */
        fun from(data: Map<String, String>): OriginatePush? {
            val id = data[KEY_ID]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val to = data[KEY_TO]?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_TO_LENGTH } ?: return null
            if (!to.withIndex().all { (i, c) -> c.isDigit() && c.code < 128 || c == '*' || c == '#' || (c == '+' && i == 0) }) return null
            return OriginatePush(id, to)
        }
    }
}

/** How the originate leg is recorded. */
object OriginateCall {

    /**
     * The ring that carries an originate marker is plumbing, not a call: it
     * leaves no history row, answered or not. The outgoing call it leads to
     * is recorded as any outgoing call is.
     */
    fun recordsHistory(originated: Boolean): Boolean = !originated
}
