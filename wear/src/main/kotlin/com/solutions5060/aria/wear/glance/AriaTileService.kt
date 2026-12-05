package com.solutions5060.aria.wear.glance

import android.content.ComponentName
import android.content.Context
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
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.recents.Recents
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.status.WatchStatus
import com.solutions5060.aria.wear.voicemail.WatchVoicemailRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks the tile and the complication to redraw after the stored glance changed. */
object GlanceUpdates {
    fun request(context: Context) {
        val appContext = context.applicationContext
        // A redraw is a courtesy: a system that cannot take the request must not break the caller.
        try {
            TileService.getUpdater(appContext).requestUpdate(AriaTileService::class.java)
            ComplicationDataSourceUpdateRequester
                .create(appContext, ComponentName(appContext, AriaComplicationService::class.java))
                .requestUpdateAll()
        } catch (_: RuntimeException) {
        }
    }
}

/**
 * The tile reads the stored glance. Only a tile request on the system's schedule asks the
 * network, and at most once per [FRESHNESS_MILLIS]; nothing here polls.
 */
class AriaTileService : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        SuspendToFutureAdapter.launchFuture(Dispatchers.Main.immediate) {
            val context = applicationContext
            val glance = withContext(Dispatchers.IO) { currentGlance(context) }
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
            ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build()
        }

    private fun currentGlance(context: Context): WatchGlance {
        WatchStatus.refresh(context)
        val store = PrefsGlanceStore(context)
        val online = WatchStatus.current.value.let { it == WatchLineStatus.READY || it == WatchLineStatus.NOT_REGISTERED }
        val prefs = context.getSharedPreferences(EnginePrefs.NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!online || !RefreshGate.due(prefs.getLong(KEY_REFRESHED_AT, 0L), now, FRESHNESS_MILLIS)) return store.load()
        prefs.edit().putLong(KEY_REFRESHED_AT, now).apply()
        return GlanceRefresher(
            store = store,
            unreadVoicemail = { WatchVoicemailRepository(WatchApi.client(context), WatchApi.auth(context)).unreadCount() },
            missedSince = { since ->
                val repo = SelfServiceRepository(WatchApi.client(context), WatchApi.auth(context))
                val own = WatchAccountStore(context).extensionId().orEmpty()
                Recents.missedSince(Recents.from(repo.serverCalls(limit = RECENT_CALLS), own), since)
            },
            // Messages are counted when the Messages screen loads; the tile shows that count.
            unreadMessages = { store.load().unreadMessages },
            // This tile is being drawn right now; the complication follows the stored glance.
            onChanged = {
                ComplicationDataSourceUpdateRequester
                    .create(context, ComponentName(context, AriaComplicationService::class.java))
                    .requestUpdateAll()
            },
        ).refresh()
    }

    private companion object {
        const val RESOURCES_VERSION = "1"
        const val FRESHNESS_MILLIS = 900_000L
        const val RECENT_CALLS = 50
        const val KEY_REFRESHED_AT = "glance_tile_refreshed_at"
    }
}
