package com.solutions5060.aria.call

/**
 * Ends the engine reported for incoming calls this app has no record of yet, by call token. The core can
 * report a call that ended before its offer was fetched (answered elsewhere, or the caller gave up) before
 * Telecom has created the call's connection: the ring that follows ends at once, for that reason, instead of
 * ringing until its timeout and filing a plain missed call. Main thread only.
 */
class EarlyEnds(private val capacity: Int = 16) {
    private val ends = LinkedHashMap<String, EndReason>()

    fun put(token: String, reason: EndReason) {
        ends.remove(token)
        ends[token] = reason
        while (ends.size > capacity) ends.remove(ends.keys.first())
    }

    /** The end reported for [token] before its ring, once. */
    fun take(token: String): EndReason? = ends.remove(token)

    companion object {
        /** The call token in an offered call's id (`incoming-<token>`), or null for any other id. */
        fun tokenOf(callId: String): String? =
            callId.removePrefix("incoming-").takeIf { callId.startsWith("incoming-") && it.isNotEmpty() }
    }
}
