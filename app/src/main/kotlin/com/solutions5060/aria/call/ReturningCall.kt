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
}
