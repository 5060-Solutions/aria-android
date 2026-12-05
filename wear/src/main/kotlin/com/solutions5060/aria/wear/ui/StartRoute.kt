package com.solutions5060.aria.wear.ui

import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.status.WatchStatus

/**
 * The screens a tile or complication tap may open. The launcher activity is exported, so
 * the extra is checked against this list: anything else is ignored.
 */
object StartRoute {
    const val EXTRA = "com.solutions5060.aria.wear.extra.START_ROUTE"

    const val VOICEMAIL = "voicemail"
    const val RECENTS = "recents"
    const val MESSAGES = "messages"
    const val KEYPAD = "keypad"

    private val known = mapOf(
        VOICEMAIL to Routes.VOICEMAIL,
        RECENTS to Routes.RECENTS,
        MESSAGES to Routes.MESSAGES,
        KEYPAD to Routes.KEYPAD,
    )

    /** The navigation route for [value], or null when it is not one of the four. */
    fun routeOf(value: String?): String? = known[value]

    /** The first screen for [status]: "Set up on your phone" until the watch has an account, then Home. */
    fun forStatus(status: WatchLineStatus): String =
        if (WatchStatus.needsSetup(status)) Routes.PAIR_FROM_PHONE else Routes.HOME
}
