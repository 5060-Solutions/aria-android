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
import com.solutions5060.aria.wear.call.PhoneCallMirror
import com.solutions5060.aria.wear.call.PullOutcome
import com.solutions5060.aria.wear.call.WatchCallActivity
import com.solutions5060.aria.wear.call.WatchCallManager
import com.solutions5060.aria.wear.settings.WatchLanguage
import com.solutions5060.aria.watch.WatchPairResult
import com.solutions5060.aria.watch.WatchSetupAnswer
import com.solutions5060.aria.wear.account.WatchAccountChanges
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
            WatchSetupAnswer.fromBytes(event.data)?.let { WatchSetup.asker(this).onAnswer(event.sourceNodeId, it) }
            return
        }
        if (event.path != WatchPaths.PAIR) return
        runBlocking {
            WatchAccountChanges.serialized {
                handler { result ->
                    if (result.error == null) WatchSetup.paired()
                    reply(event.sourceNodeId, result)
                    if (result.error == null) WatchPush.resumePending(applicationContext)
                }.onPair(event.data)
                WatchStatus.refresh(applicationContext)
            }
        }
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
                    item.data?.let { bytes ->
                        runBlocking { WatchAccountChanges.serialized { handler { }.onPairingState(bytes) } }
                    }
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
     * (the phone follows it to "Moved to …") or the failure. A request that comes after the
     * phone stopped waiting (it moved the call itself), or while the watch has a call, is
     * answered with a refusal and nothing else.
     */
    private fun take(nodeId: String, take: WatchCallTake) {
        val app = applicationContext
        if (take.isStale(System.currentTimeMillis())) {
            send(nodeId, WatchCallTakeResult(false, null, WatchCallTakeResult.STALE))
            return
        }
        val ready = WatchAccountStore(app).sipCredentials() != null && !WatchStatus.needsSetup(WatchStatus.current.value)
        if (!ready) {
            send(nodeId, WatchCallTakeResult(false, null, WatchCallTakeResult.NOT_READY))
            return
        }
        if (WatchCallManager.call.value?.isLive == true) {
            send(nodeId, WatchCallTakeResult(false, null, WatchCallTakeResult.BUSY))
            return
        }
        send(nodeId, WatchCallTakeResult(true, null, null))
        WatchCallActivity.show(app)
        val started = WatchCallManager.startPull(app, take) { outcome -> send(nodeId, result(outcome)) }
        // Already pulling a call: the phone keeps this one rather than moving it to a busy watch.
        if (!started) send(nodeId, WatchCallTakeResult(false, null, WatchCallTakeResult.BUSY))
    }

    private fun result(outcome: PullOutcome): WatchCallTakeResult = when (outcome) {
        is PullOutcome.Requested -> WatchCallTakeResult(true, outcome.moveId, null, outcome.callId)
        is PullOutcome.Failed ->
            WatchCallTakeResult(false, null, outcome.detail?.takeIf { it == WatchCallTakeResult.BUSY } ?: "failed")
        PullOutcome.NotFound -> WatchCallTakeResult(false, null, "notfound")
        PullOutcome.NotMovable -> WatchCallTakeResult(false, null, "notmovable")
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
