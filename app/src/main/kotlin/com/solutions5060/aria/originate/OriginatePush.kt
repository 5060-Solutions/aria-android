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

        /** The marker the gateway's offer carried (`x_aria_originate`), read by the same character rules. */
        fun fromOffer(marker: uniffi.aria_mobile.OriginateMarker?): OriginatePush? =
            marker?.let { from(mapOf(KEY_ID to it.id, KEY_TO to it.to)) }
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

    /** The originate leg is answered inactive and carries no audio: no audio bridge, no microphone service. */
    fun usesAudio(originated: Boolean): Boolean = !originated

    /** Voicemail follow-up and call transcription are for calls with audio, never for the originate leg. */
    fun runsPostCallWork(originated: Boolean): Boolean = !originated

    /**
     * The marker to wait on: the push's, and only when the offer carries exactly the same id and
     * number. A push without a matching offer (or an offer without a push) is never dialed on.
     */
    fun agreedMarker(push: OriginatePush?, offer: OriginatePush?): OriginatePush? =
        push?.takeIf { offer != null && it == offer }

    /**
     * Whether to follow the gateway's status after the user answered. The PBX hangs up its leg right
     * after the REFER, so a leg that already ended during the accept is still waited on; only the
     * user's own hangup means they no longer want the call.
     */
    fun watchAfterAnswer(hasMarker: Boolean, localHangupRequested: Boolean): Boolean =
        hasMarker && !localHangupRequested

    /** [to] as people read it: the ring's "Your call to <number>" and the system call UI use this, never the raw digits. */
    fun shownNumber(to: String): String = com.solutions5060.aria.ui.components.PhoneFormat.display(to)
}
