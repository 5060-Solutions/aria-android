package com.solutions5060.aria.watch

import com.solutions5060.aria.history.CallHistoryEntry
import com.solutions5060.aria.history.ServerHistory

/**
 * History's incoming calls as the watch's Recents needs them ([PhoneRecentCalls]): the caller's
 * key, when the call rang and, where History says more than the PBX's record, how it ended.
 * Pure; unit-tested.
 */
object WatchRecentCalls {
    fun from(history: List<CallHistoryEntry>, tenantDomain: String, extension: String): PhoneRecentCalls =
        PhoneRecentCalls(
            tenantDomain = tenantDomain,
            extension = extension,
            calls = history
                .filter { it.lineId == null && it.direction == "inbound" && it.dialNumber != null }
                .sortedByDescending { it.timestamp }
                .take(PhoneRecentCalls.MAX_CALLS)
                .map { PhoneRecentCall(ServerHistory.partyKey(it.remoteUri), it.timestamp, outcome(it)) },
        )

    /** In the order History's summary reads an entry ([com.solutions5060.aria.history.CallHistoryRecorder.summary]). */
    private fun outcome(entry: CallHistoryEntry): RecentOutcome? = when {
        entry.missed && entry.onAnotherCall -> RecentOutcome.MISSED_ON_ANOTHER_CALL
        entry.missed -> null
        entry.rejected -> RecentOutcome.DECLINED
        entry.answeredElsewhere -> RecentOutcome.ANSWERED_ELSEWHERE
        else -> null
    }
}
