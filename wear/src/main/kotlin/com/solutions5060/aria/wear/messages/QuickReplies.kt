package com.solutions5060.aria.wear.messages

import com.solutions5060.aria.messaging.SmsSegments
import com.solutions5060.aria.wear.R

object QuickReplies {
    /** Shown above dictation and the keyboard; resource ids so they translate. */
    val DEFAULTS: List<Int> = listOf(
        R.string.wear_quick_reply_on_my_way,
        R.string.wear_quick_reply_call_you_back,
        R.string.wear_quick_reply_yes,
        R.string.wear_quick_reply_no,
        R.string.wear_quick_reply_thanks,
    )

    /** A text from the watch stays short: longer ones are written on the phone. */
    const val MAX_SMS_SEGMENTS = 3

    /** Null when sendable; else a reason resource id (empty, too long for [MAX_SMS_SEGMENTS], opted out). */
    fun problem(body: String, optedOut: Boolean): Int? = when {
        optedOut -> R.string.wear_reply_opted_out
        body.isBlank() -> R.string.wear_reply_empty
        SmsSegments.count(body).segments > MAX_SMS_SEGMENTS -> R.string.wear_reply_too_long
        else -> null
    }
}
