package com.solutions5060.aria.watch

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.solutions5060.aria.AppLanguage
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.call.CallPhase
import com.solutions5060.aria.call.CallUiState
import com.solutions5060.aria.move.CallMoveCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The phone's side of the watch link for calls and settings: "Move to watch", the call the
 * phone has now (for the watch's "Move here"), and the app language the watch follows.
 */
object WatchHandoff {
    private const val TAG = "WatchHandoff"

    /** The watch's answers to "Move to watch", from [PhoneWearListenerService]. */
    val results = MutableSharedFlow<WatchCallTakeResult>(extraBufferCapacity = 8)

    /** The paired watch's name while it is connected and has Aria; null otherwise ("Move to watch" hides). */
    fun watchName(context: Context): Flow<String?> {
        val store = PrefsWatchPairingStore(context.applicationContext)
        return WatchPresence.watches.map { nodes ->
            if (!store.paired) return@map null
            val node = nodes.firstOrNull { it.id == store.nodeId } ?: nodes.singleOrNull()?.takeIf { store.nodeId == null }
            node?.let { store.watchName?.takeIf { n -> n.isNotBlank() } ?: it.displayName }
        }
    }

    /** "Move to watch" for the phone's call with [remoteUri]. */
    fun moveToWatch(context: Context, remoteUri: String, name: String?, startedAtMillis: Long?, watchName: String) {
        val app = context.applicationContext
        CallMoveCoordinator.startMovingTo(remoteUri, watchName)
        val take = WatchCallTake(null, remoteUri, name, startedAtMillis, Build.MODEL.orEmpty())
        AppScope.scope.launch {
            val handoff = WatchCallHandoff(
                link = GmsWatchLink(app),
                results = results,
                fallback = { moveFromPhone(remoteUri, watchName) },
                follow = { moveId, callId -> CallMoveCoordinator.followWatchPull(moveId, callId, remoteUri, watchName) },
            )
            val outcome = handoff.moveToWatch(take)
            Log.i(TAG, "Move to watch: $outcome")
        }
    }

    /** The watch could not pull the call: move it from here, to the watch's registration. */
    private suspend fun moveFromPhone(remoteUri: String, watchName: String) {
        val target = try {
            WatchCallHandoff.watchTarget(CallMoveCoordinator.targets(remoteUri), watchName)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        }
        if (target != null) {
            CallMoveCoordinator.moveTo(remoteUri, target)
        } else {
            CallMoveCoordinator.failMovingTo()
        }
    }

    /**
     * From app start: the language now, and the phone's live call whenever it changes (the
     * watch's Home leads with "Move here" while there is one).
     */
    fun start(context: Context) {
        val app = context.applicationContext
        publishSettings(app)
        AppScope.scope.launch {
            CallManager.calls
                .map { calls -> phoneCall(calls) }
                .distinctUntilChanged()
                .collect { publishCall(app, it) }
        }
    }

    /** The call the watch may pull: the first answered call here (active or held), with its start in wall time. */
    internal fun phoneCall(calls: List<CallUiState>): PhoneCallState {
        val call = calls.firstOrNull { it.phase == CallPhase.ACTIVE || it.phase == CallPhase.HELD } ?: return PhoneCallState.NONE
        val started = call.connectedAtElapsed?.let { System.currentTimeMillis() - (SystemClock.elapsedRealtime() - it) }
        // Rounded to the second, so the item is not rewritten for every state change of the same call.
        return PhoneCallState(true, null, call.remoteUri, call.remoteName, started?.let { it / 1000 * 1000 }, Build.MODEL.orEmpty())
    }

    /** Tells the watch about the phone's call ([PhoneCallState.NONE] when there is none), for its "Move here". */
    fun publishCall(context: Context, state: PhoneCallState) = put(context, WatchPaths.PHONE_CALL, state.toBytes())

    /** Tells the watch the phone app's language, which the watch follows by default. */
    fun publishSettings(context: Context) = put(context, WatchPaths.PHONE_SETTINGS, PhoneSettings(AppLanguage.current()).toBytes())

    private fun put(context: Context, path: String, bytes: ByteArray) {
        val app = context.applicationContext
        AppScope.scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val request = PutDataRequest.create(path).setData(bytes).setUrgent()
                    Tasks.await(Wearable.getDataClient(app).putDataItem(request))
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // No Play services or no Wear OS app: nothing to tell.
                Log.d(TAG, "Not published to the watch: ${e.javaClass.simpleName}")
            }
        }
    }
}
