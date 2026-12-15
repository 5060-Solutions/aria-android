package com.solutions5060.aria.wear.glance

import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.concurrent.futures.SuspendToFutureAdapter
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.common.util.concurrent.ListenableFuture
import com.solutions5060.aria.pbx.SelfServiceRepository
import com.solutions5060.aria.service.EnginePrefs
import com.solutions5060.aria.wear.WatchScope
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.recents.PhoneRecents
import com.solutions5060.aria.wear.recents.Recents
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.status.WatchStatus
import com.solutions5060.aria.wear.voicemail.WatchVoicemailRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** Asks the tile and the complication to redraw after the stored glance changed. */
object GlanceUpdates {
    private const val TAG = "GlanceUpdates"

    fun request(context: Context) {
        val appContext = context.applicationContext
        // A redraw is a courtesy: a system that cannot take the request must not break the caller.
        try {
            TileService.getUpdater(appContext).requestUpdate(AriaTileService::class.java)
            ComplicationDataSourceUpdateRequester
                .create(appContext, ComponentName(appContext, AriaComplicationService::class.java))
                .requestUpdateAll()
        } catch (e: RuntimeException) {
            Log.d(TAG, "Redraw not requested: ${e.javaClass.simpleName}")
        }
    }
}

/**
 * The tile is always drawn from the stored glance, at once. A request that is due (at most once per
 * [FRESHNESS_MILLIS]) also refreshes in the background, for at most [REFRESH_TIMEOUT_MILLIS], and
 * asks for one more redraw when the counts changed. Nothing here polls.
 */
class AriaTileService : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        SuspendToFutureAdapter.launchFuture(Dispatchers.Main.immediate) {
            val context = applicationContext
            val glance = withContext(Dispatchers.IO) {
                WatchStatus.refresh(context)
                PrefsGlanceStore(context).load()
            }
            refreshInBackground(context)
            val layout = AriaTileLayout.build(context, requestParams.deviceConfiguration, glance, WatchStatus.current.value)
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RESOURCES_VERSION)
                .setFreshnessIntervalMillis(FRESHNESS_MILLIS)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout))
                .build()
        }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        SuspendToFutureAdapter.launchFuture(Dispatchers.Main.immediate) {
            AriaTileLayout.resources(RESOURCES_VERSION)
        }

    private fun refreshInBackground(context: Context) {
        val status = WatchStatus.current.value
        if (status != WatchLineStatus.READY && status != WatchLineStatus.NOT_REGISTERED) return
        // One refresh at a time, however many redraws the system asks for.
        if (!running.compareAndSet(false, true)) return
        WatchScope.scope.launch {
            try {
                val store = PrefsGlanceStore(context)
                val prefs = context.getSharedPreferences(EnginePrefs.NAME, Context.MODE_PRIVATE)
                var changed = false
                // One fetch of the recent calls serves the count and the last missed call.
                val recents by lazy {
                    val repo = SelfServiceRepository(WatchApi.client(context), WatchApi.auth(context))
                    val own = WatchAccountStore(context).extensionId().orEmpty()
                    val calls = repo.serverCalls(limit = RECENT_CALLS)
                    Recents.from(calls, own, PhoneRecents.outcomes(context, calls))
                }
                val refresher = GlanceRefresher(
                    store = store,
                    unreadVoicemail = { WatchVoicemailRepository(WatchApi.client(context), WatchApi.auth(context)).unreadCount() },
                    missedSince = { since -> Recents.missedSince(recents, since) },
                    lastMissed = { LastMissed.of(Recents.lastMissed(recents)) },
                    // Messages are counted when the Messages screen loads; the tile shows that count.
                    unreadMessages = { store.load().unreadMessages },
                    onChanged = { changed = true },
                    onPartFailed = { part, e -> Log.w(TAG, "Glance $part failed: ${e.javaClass.simpleName}") },
                )
                val completed = TileRefresh.run(
                    lastAtMillis = prefs.getLong(KEY_REFRESHED_AT, 0L),
                    nowMillis = System.currentTimeMillis(),
                    intervalMillis = FRESHNESS_MILLIS,
                    timeoutMillis = REFRESH_TIMEOUT_MILLIS,
                    markDone = { prefs.edit().putLong(KEY_REFRESHED_AT, it).apply() },
                ) {
                    // The PBX calls block; awaiting a separate job lets the timeout end the wait.
                    async(Dispatchers.IO) { refresher.refresh() }.await()
                }
                if (completed && changed) GlanceUpdates.request(context)
            } finally {
                running.set(false)
            }
        }
    }

    private companion object {
        const val TAG = "AriaTileService"
        // "2": the count icons.
        const val RESOURCES_VERSION = "2"
        const val FRESHNESS_MILLIS = 900_000L
        const val REFRESH_TIMEOUT_MILLIS = 8_000L
        const val RECENT_CALLS = 50
        const val KEY_REFRESHED_AT = "glance_tile_refreshed_at"
        val running = AtomicBoolean(false)
    }
}
