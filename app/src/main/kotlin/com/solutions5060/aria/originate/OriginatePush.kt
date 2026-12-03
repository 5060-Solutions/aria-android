package com.solutions5060.aria.originate

import com.solutions5060.aria.call.EndReason

/**
 * An FCM call push that is the PBX ringing this device so the user can place
 * a call from it: `originateId` and `originateTo`. The call rings as "Your
 * call to <to>" and is answered by the user, never automatically; once
 * answered the gateway dials [to] (the REFER), and the call reads as an
 * outgoing call to it.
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

/** How a call the user placed from another device is recorded. */
object OriginateCall {

    /**
     * A ring nobody answered, or one the user declined, was a call that did
     * not go through, not a missed or declined incoming call.
     */
    fun historyReason(reason: EndReason, originated: Boolean): EndReason =
        if (originated && (reason == EndReason.MISSED || reason == EndReason.REJECTED)) EndReason.FAILED else reason
}
