package com.solutions5060.aria.wear.service

import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.watch.WatchPairResult
import com.solutions5060.aria.watch.WatchSetupAnswer
import com.solutions5060.aria.wear.account.WatchSetup
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchPairingHandler
import com.solutions5060.aria.wear.account.WatchRegistration
import com.solutions5060.aria.wear.status.WatchStatus
import kotlinx.coroutines.runBlocking

/** Receives the phone's pair message, its pairing state and its setup answer. Callbacks run off the main thread. */
class WearListenerService : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == WatchPaths.SETUP_REQUEST_RESULT) {
            WatchSetupAnswer.fromBytes(event.data)?.let { WatchSetup.asker(this).onAnswer(it) }
            return
        }
        if (event.path != WatchPaths.PAIR) return
        handler { result -> reply(event.sourceNodeId, result) }.onPair(event.data)
        WatchStatus.refresh(this)
    }

    override fun onDataChanged(events: DataEventBuffer) {
        for (event in events) {
            val item = event.dataItem
            if (event.type != DataEvent.TYPE_CHANGED || item.uri.path != WatchPaths.PAIRING_STATE) continue
            handler { }.onPairingState(item.data ?: continue)
        }
        WatchStatus.refresh(this)
    }

    private fun handler(reply: (WatchPairResult) -> Unit): WatchPairingHandler {
        val store = WatchAccountStore(this)
        return WatchPairingHandler(
            store = store,
            register = {
                WatchRegistration.of(this).register()
            },
            wipe = { WatchSignOut.wipe(this) },
            reply = reply,
            unregisterGateway = { runBlocking { WatchSignOut.unregisterFromGateway(this@WearListenerService) } },
        )
    }

    private fun reply(nodeId: String, result: WatchPairResult) {
        try {
            WatchPhoneLink.send(this, nodeId, WatchPaths.PAIR_RESULT, result.toBytes())
        } catch (e: Exception) {
            Log.w(TAG, "Pair result not delivered: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "WearListenerService"
    }
}
