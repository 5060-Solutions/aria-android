package com.solutions5060.aria.wear.recents

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import com.solutions5060.aria.pbx.ServerCall
import com.solutions5060.aria.watch.PhoneRecentCalls
import com.solutions5060.aria.watch.RecentOutcome
import com.solutions5060.aria.watch.RecentOutcomeMatch
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.wear.account.WatchAccountStore
import java.util.concurrent.TimeUnit

/**
 * The phone's History, as far as the watch's Recents needs it: its incoming calls and how each
 * ended ([WatchPaths.PHONE_RECENT_CALLS]), so a call answered on another device or missed while
 * on another call reads the same here as on the phone.
 */
object PhoneRecents {
    private const val TAG = "PhoneRecents"
    private const val DATA_LAYER_WAIT_SECONDS = 3L

    /**
     * Record id to the phone's outcome for [calls], when [phone] is about the held account
     * ([tenantDomain], [extension]); none otherwise. Only certain matches count
     * ([RecentOutcomeMatch]).
     */
    fun outcomes(calls: List<ServerCall>, tenantDomain: String, extension: String, phone: PhoneRecentCalls?): Map<String, RecentOutcome> {
        val mine = phone?.callsFor(tenantDomain, extension).orEmpty()
        if (mine.isEmpty()) return emptyMap()
        return RecentOutcomeMatch.outcomes(calls, extension, mine)
    }

    /** [outcomes] for the held account, with the phone's list read from the Data Layer. Blocks; call off the main thread. */
    fun outcomes(context: Context, calls: List<ServerCall>): Map<String, RecentOutcome> {
        val account = WatchAccountStore(context).account() ?: return emptyMap()
        return outcomes(calls, account.tenantDomain, account.extension, read(context))
    }

    /** The phone's last list; null without a phone, or when the Data Layer does not answer in time. */
    private fun read(context: Context): PhoneRecentCalls? = try {
        val uri = Uri.Builder().scheme("wear").authority("*").path(WatchPaths.PHONE_RECENT_CALLS).build()
        val buffer = Tasks.await(Wearable.getDataClient(context).getDataItems(uri), DATA_LAYER_WAIT_SECONDS, TimeUnit.SECONDS)
        try {
            buffer.firstOrNull()?.data?.let { PhoneRecentCalls.fromBytes(it) }
        } finally {
            buffer.release()
        }
    } catch (e: Exception) {
        // No phone, or the Data Layer is unavailable: the PBX's own labels stand.
        Log.d(TAG, "Phone history not read: ${e.javaClass.simpleName}")
        null
    }
}
