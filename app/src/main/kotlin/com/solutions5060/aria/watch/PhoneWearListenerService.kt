package com.solutions5060.aria.watch

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/** Receives the watch's answers: the pair result and a watch-side sign-out. */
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
}
