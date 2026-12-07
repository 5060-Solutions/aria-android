package com.solutions5060.aria.watch

import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.solutions5060.aria.AppScope
import kotlinx.coroutines.launch

/** Receives the watch's answers (the pair result, a watch-side sign-out) and whether the watch is connected. */
class PhoneWearListenerService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        val controller = WatchPairing.controller(this)
        when (event.path) {
            WatchPaths.PAIR_RESULT ->
                controller.onPairResult(WatchPairResult.fromBytes(event.data) ?: return)
            WatchPaths.WATCH_SIGNED_OUT ->
                controller.onWatchSignedOut(WatchPairingState.fromBytes(event.data) ?: return)
        }
    }

    override fun onCapabilityChanged(info: CapabilityInfo) {
        if (info.name != WatchPaths.CAPABILITY_WATCH) return
        val app = applicationContext
        val connected = pairedWatchReachable(PrefsWatchPairingStore(app).nodeId, info.nodes.map { it.id })
        AppScope.scope.launch { WatchPairing.connectedSync(app).onLinkEvent(connected) }
    }
}
