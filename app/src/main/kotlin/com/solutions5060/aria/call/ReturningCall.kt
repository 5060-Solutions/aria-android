package com.solutions5060.aria.call

/**
 * A call the PBX rings back to the user because a move failed and the device it was on had already
 * let go (`X-Aria-Returning`). The caller is the far party, named as usual; the ring adds
 * "Your call is coming back". An emergency call can come back several times, each a new ring.
 */
object ReturningCall {
    /** The FCM data key the gateway sets (to the header's value, `move`) on such a ring. */
    const val KEY = "returning"

    /** Whether an incoming-call push says the call is coming back: any non-blank value counts. */
    fun fromPush(data: Map<String, String>): Boolean = !data[KEY].isNullOrBlank()

    /**
     * Whether a ring the PBX marked as returning shows "Your call is coming back": not when another
     * label owns the ring (a Hold for me return, a call to place, a move).
     */
    fun applies(marked: Boolean, holdReturnId: String?, originateTo: String?, movingFrom: String?): Boolean =
        marked && holdReturnId == null && originateTo == null && movingFrom == null

    /** How long one missed call coming back stands for the rounds after it, per far party. */
    const val MISSED_WINDOW_MS = 10 * 60 * 1000L

    /**
     * One missed row per far party for a call coming back: the PBX rings it again every 30 s
     * (`Reason: SIP;cause=480` ends each round), and each unanswered round would otherwise add one.
     */
    val missedRows = MissedGate(MISSED_WINDOW_MS)

    /** Says yes to the first claim for a party, then no until [windowMs] has passed since that claim. */
    class MissedGate(private val windowMs: Long) {
        private val last = HashMap<String, Long>()

        /** Whether to file the missed call from [remote] now. */
        @Synchronized
        fun claim(remote: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
            last.entries.removeAll { nowMillis - it.value >= windowMs }
            if (last.containsKey(remote)) return false
            last[remote] = nowMillis
            return true
        }

        /** The call coming back from [remote] was answered: the next unanswered return is a new miss. */
        @Synchronized
        fun release(remote: String) {
            last.remove(remote)
        }
    }
}
