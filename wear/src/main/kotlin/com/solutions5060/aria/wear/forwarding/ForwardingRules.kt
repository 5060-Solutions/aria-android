package com.solutions5060.aria.wear.forwarding

import com.solutions5060.aria.pbx.CallForward
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.recents.RecentCall

object ForwardingRules {
    /** The phone's ForwardingScreen default. */
    const val DEFAULT_RING_TIMEOUT_SECS = 20

    /** The order shown: unconditional, busy, no answer. */
    val ORDER: List<ForwardType> = listOf(ForwardType.UNCONDITIONAL, ForwardType.BUSY, ForwardType.NO_ANSWER)

    /** Turning a switch on with no destination opens the destination picker instead of saving. */
    fun needsDestination(existing: CallForward?, enabling: Boolean): Boolean =
        enabling && (existing == null || existing.destination.isBlank())

    /** Emergency numbers are refused as destinations before asking the PBX; a string resource id, or null. */
    fun destinationError(destination: String, isEmergency: (String) -> Boolean): Int? =
        if (isEmergency(destination)) R.string.wear_forward_emergency else null

    /** The first [limit] distinct dialable numbers of the recent calls, in order. */
    fun recentDestinations(calls: List<RecentCall>, limit: Int = 5): List<RecentCall> =
        calls.filter { it.dialable != null }.distinctBy { it.dialable }.take(limit)
}
