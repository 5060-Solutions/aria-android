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
import com.solutions5060.aria.history.CallHistoryStore
import com.solutions5060.aria.move.CallMoveCoordinator
import com.solutions5060.aria.service.EngineManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The phone's side of the watch link for calls and settings: "Move to watch", the call the
 * phone has now (for the watch's "Move here"), the app language the watch follows, and
 * History's incoming calls for the watch's Recents.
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
        // The PBX's id for this call when the phone knows it; the watch otherwise finds it by number.
        val callId = CallMoveCoordinator.holdCallFor(remoteUri)?.id
        val take = WatchCallTake(callId, remoteUri, name, startedAtMillis, Build.MODEL.orEmpty())
        AppScope.scope.launch {
            val handoff = WatchCallHandoff(
                link = GmsWatchLink(app),
                results = results,
                fallback = { moveFromPhone(remoteUri, watchName) },
                follow = { moveId, pbxCallId -> CallMoveCoordinator.followWatchPull(moveId, pbxCallId, remoteUri, watchName) },
                giveUp = { CallMoveCoordinator.failMovingTo() },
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
     * watch's Home leads with "Move here" while there is one), rewritten every
     * [PhoneCallState.REPUBLISH_MS] while it is up so the watch can tell when this app is gone.
     */
    fun start(context: Context) {
        val app = context.applicationContext
        publishSettings(app)
        AppScope.scope.launch {
            // History's incoming calls, whenever History changes, for the watch's Recents.
            CallHistoryStore.changes
                .map { withContext(Dispatchers.IO) { recentCalls(app) } }
                .distinctUntilChanged()
                .collect { put(app, WatchPaths.PHONE_RECENT_CALLS, it.toBytes()) }
        }
        AppScope.scope.launch {
            CallManager.calls
                .map { calls -> phoneCall(calls) }
                .distinctUntilChanged()
                .collectLatest { state ->
                    publishCall(app, state.copy(updatedAtMillis = System.currentTimeMillis()))
                    while (state.active) {
                        delay(PhoneCallState.REPUBLISH_MS)
                        publishCall(app, state.copy(updatedAtMillis = System.currentTimeMillis()))
                    }
                }
        }
    }

    /** The call the watch may pull: the first answered call here (active or held), with its start in wall time. */
    internal fun phoneCall(calls: List<CallUiState>): PhoneCallState {
        val call = calls.firstOrNull { it.phase == CallPhase.ACTIVE || it.phase == CallPhase.HELD } ?: return PhoneCallState.NONE
        val started = call.connectedAtElapsed?.let { System.currentTimeMillis() - (SystemClock.elapsedRealtime() - it) }
        // Rounded to the second, so the item is not rewritten for every state change of the same call.
        return PhoneCallState(true, null, call.remoteUri, call.remoteName, started?.let { it / 1000 * 1000 }, Build.MODEL.orEmpty())
    }

    /** History's incoming calls for the signed-in account; none while signed out. */
    private fun recentCalls(context: Context): PhoneRecentCalls {
        val credentials = EngineManager.savedCredentials(context)
            ?: return PhoneRecentCalls("", "", emptyList())
        val prefs = context.getSharedPreferences(EngineManager.PREFS_NAME, Context.MODE_PRIVATE)
        val tenantDomain = prefs.getString("tenant_domain", "") ?: ""
        val history = try {
            CallHistoryStore.load(context)
        } catch (e: Exception) {
            Log.d(TAG, "History not read for the watch: ${e.javaClass.simpleName}")
            emptyList()
        }
        return WatchRecentCalls.from(history, tenantDomain, credentials.username)
    }

    /** Tells the watch about the phone's call ([PhoneCallState.NONE] when there is none), for its "Move here". */
    fun publishCall(context: Context, state: PhoneCallState) = put(context, WatchPaths.PHONE_CALL, state.toBytes())

    /**
     * Tells the watch the phone app's language, which the watch follows by default: the one
     * chosen in the app, else the system's when the app has it, else none (the watch's own).
     */
    fun publishSettings(context: Context) = put(context, WatchPaths.PHONE_SETTINGS, PhoneSettings(AppLanguage.effective()).toBytes())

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
