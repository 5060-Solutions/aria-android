package com.solutions5060.aria.watch

import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.solutions5060.aria.AppScope
import kotlinx.coroutines.launch

/** Receives the watch's answers (the pair result, a watch-side sign-out, a setup request) and whether the watch is connected. */
class PhoneWearListenerService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        val controller = WatchPairing.controller(this)
        when (event.path) {
            WatchPaths.CALL_TAKE_RESULT ->
                WatchCallTakeResult.fromBytes(event.data)?.let { WatchHandoff.results.tryEmit(it) }
            WatchPaths.PAIR_RESULT ->
                controller.onPairResult(event.sourceNodeId, WatchPairResult.fromBytes(event.data) ?: return)
            WatchPaths.WATCH_SIGNED_OUT -> {
                val unpaired = controller.onWatchSignedOut(event.sourceNodeId, WatchPairingState.fromBytes(event.data) ?: return)
                // Signed out on the watch: like Remove, never sign it straight back in automatically.
                if (unpaired) WatchPairing.setupOffer(this).notNow(event.sourceNodeId)
            }
            // An unpaired watch asks to be set up: offer it in a notification, never pair here.
            WatchPaths.SETUP_REQUEST -> {
                val app = applicationContext
                val nodeId = event.sourceNodeId
                AppScope.scope.launch { WatchPairing.setupRequests(app).onSetupRequest(nodeId) }
                AppScope.scope.launch { WatchPresence.refresh(app, allowAutomaticSetup = false) }
            }
        }
    }

    override fun onCapabilityChanged(info: CapabilityInfo) {
        if (info.name != WatchPaths.CAPABILITY_WATCH) return
        val app = applicationContext
        val connected = pairedWatchReachable(PrefsWatchPairingStore(app).nodeId, info.nodes.map { it.id })
        AppScope.scope.launch { WatchPairing.connectedSync(app).onLinkEvent(connected) }
        AppScope.scope.launch { WatchPresence.refresh(app) }
    }
}
