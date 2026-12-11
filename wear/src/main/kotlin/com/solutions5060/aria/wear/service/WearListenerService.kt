package com.solutions5060.aria.wear.service

import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.solutions5060.aria.watch.PhoneCallState
import com.solutions5060.aria.watch.PhoneSettings
import com.solutions5060.aria.watch.WatchCallTake
import com.solutions5060.aria.watch.WatchCallTakeResult
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.wear.WatchScope
import com.solutions5060.aria.wear.call.PhoneCallMirror
import com.solutions5060.aria.wear.call.PullOutcome
import com.solutions5060.aria.wear.call.WatchCallActivity
import com.solutions5060.aria.wear.call.WatchCallManager
import com.solutions5060.aria.wear.settings.WatchLanguage
import kotlinx.coroutines.launch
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
        if (event.path == WatchPaths.CALL_TAKE) {
            WatchCallTake.fromBytes(event.data)?.let { take(event.sourceNodeId, it) }
            return
        }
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
            when (item.uri.path) {
                WatchPaths.PHONE_CALL ->
                    PhoneCallMirror.update(if (event.type == DataEvent.TYPE_CHANGED) item.data?.let { PhoneCallState.fromBytes(it) } else null)
                WatchPaths.PHONE_SETTINGS -> if (event.type == DataEvent.TYPE_CHANGED) {
                    item.data?.let { PhoneSettings.fromBytes(it) }?.let { WatchLanguage.onPhoneSettings(this, it) }
                }
                WatchPaths.PAIRING_STATE -> if (event.type == DataEvent.TYPE_CHANGED) {
                    item.data?.let { handler { }.onPairingState(it) }
                }
            }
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

    /**
     * The phone's "Move to watch": say at once that the watch is on it (so the phone does not
     * move the call itself), then pull the call here and report how that went: the move id
     * (the phone follows it to "Moved to …") or the failure.
     */
    private fun take(nodeId: String, take: WatchCallTake) {
        val app = applicationContext
        val ready = WatchAccountStore(app).sipCredentials() != null && !WatchStatus.needsSetup(WatchStatus.current.value)
        send(nodeId, WatchCallTakeResult(ready, null, if (ready) null else WatchCallTakeResult.NOT_READY))
        if (!ready) return
        WatchCallActivity.show(app)
        WatchScope.scope.launch {
            when (val outcome = WatchCallManager.pullHere(app, take)) {
                is PullOutcome.Requested -> send(nodeId, WatchCallTakeResult(true, outcome.moveId, null, outcome.callId))
                else -> send(nodeId, WatchCallTakeResult(false, null, outcome.javaClass.simpleName.lowercase()))
            }
        }
    }

    private fun send(nodeId: String, result: WatchCallTakeResult) {
        try {
            WatchPhoneLink.send(applicationContext, nodeId, WatchPaths.CALL_TAKE_RESULT, result.toBytes())
        } catch (e: Exception) {
            Log.w(TAG, "Take result not delivered: ${e.javaClass.simpleName}")
        }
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
