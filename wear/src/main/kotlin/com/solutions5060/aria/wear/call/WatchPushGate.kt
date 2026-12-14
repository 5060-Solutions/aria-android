package com.solutions5060.aria.wear.call

import com.solutions5060.aria.call.RecentCallTokens

/**
 * Lets each call's push through once, as the phone does. FCM can deliver a push twice, and a repeat would
 * otherwise reject a call turned away busy again and post a second "Missed call", or, once the watch holds
 * another call, ring a call that is long gone. A token already rung, answered, turned away or ended is
 * ignored for as long as [tokens] remembers it (the most recent 32).
 */
class WatchPushGate(private val tokens: RecentCallTokens = RecentCallTokens()) {
    /** True the first time [push]'s call is seen; false for a repeat. */
    fun admit(push: CallPush): Boolean = tokens.claim(push.callToken)
}
