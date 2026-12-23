package com.solutions5060.aria.wear.home

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import com.solutions5060.aria.pbx.CallForward
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.pbx.SelfServiceRepository
import com.solutions5060.aria.watch.PhoneCallState
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.call.PhoneCallMirror
import com.solutions5060.aria.wear.glance.GlanceRefresher
import com.solutions5060.aria.wear.glance.GlanceStore
import com.solutions5060.aria.wear.glance.GlanceUpdates
import com.solutions5060.aria.wear.glance.LastMissed
import com.solutions5060.aria.wear.glance.PrefsGlanceStore
import com.solutions5060.aria.wear.glance.WatchGlance
import com.solutions5060.aria.wear.recents.RecentCall
import com.solutions5060.aria.wear.recents.PhoneRecents
import com.solutions5060.aria.wear.recents.Recents
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.status.WatchStatus
import com.solutions5060.aria.wear.voicemail.WatchVoicemailRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What Home says about forwarding: Do Not Disturb first, then an always-forward, then any other forward. */
enum class ForwardingSummary {
    DND, ALWAYS, ON, OFF;

    companion object {
        fun of(dnd: Boolean, forwards: List<CallForward>): ForwardingSummary {
            val enabled = forwards.filter { it.enabled }
            return when {
                dnd -> DND
                enabled.any { it.type == ForwardType.UNCONDITIONAL } -> ALWAYS
                enabled.isNotEmpty() -> ON
                else -> OFF
            }
        }
    }
}

/** [phoneCall] is the call the paired phone has now; [forwarding] is null until the PBX has said. */
data class HomeState(
    val status: WatchLineStatus,
    val glance: WatchGlance,
    val phoneCall: PhoneCallState? = null,
    val forwarding: ForwardingSummary? = null,
)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val glanceStore: GlanceStore = PrefsGlanceStore(app)
    private val glance = MutableStateFlow(glanceStore.load())

    private val forwarding = MutableStateFlow<ForwardingSummary?>(null)

    val state: StateFlow<HomeState> = combine(WatchStatus.current, glance, PhoneCallMirror.state, forwarding, ::HomeState)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            HomeState(WatchStatus.current.value, glance.value, PhoneCallMirror.state.value, forwarding.value),
        )

    /** Reads the line status and the saved glance, then refreshes the counts once; nothing polls. */
    fun refresh() {
        val app = getApplication<Application>()
        WatchStatus.refresh(app)
        glance.value = glanceStore.load()
        viewModelScope.launch { readPhoneCall(app) }
        if (WatchStatus.current.value !in ONLINE) return
        viewModelScope.launch { loadForwarding() }
        viewModelScope.launch {
            val next = withContext(Dispatchers.IO) {
                // One fetch of the recent calls serves the count and the last missed call.
                val recents by lazy { loadRecents() }
                GlanceRefresher(
                    store = glanceStore,
                    unreadVoicemail = ::unreadVoicemail,
                    missedSince = { since -> Recents.missedSince(recents, since) },
                    lastMissed = { LastMissed.of(Recents.lastMissed(recents)) },
                    // Messages are counted when the Messages screen loads.
                    unreadMessages = { glanceStore.load().unreadMessages },
                    onChanged = { GlanceUpdates.request(app) },
                    onPartFailed = { part, e -> Log.w(TAG, "Glance $part failed: ${e.javaClass.simpleName}") },
                ).refresh()
            }
            glance.value = next
        }
    }

    /** The mirror lives in memory; after a restart the phone's last call state is still in the Data Layer. */
    private suspend fun readPhoneCall(app: Application) = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.Builder().scheme("wear").authority("*").path(WatchPaths.PHONE_CALL).build()
            val buffer = Tasks.await(Wearable.getDataClient(app).getDataItems(uri), DATA_LAYER_WAIT_SECONDS, TimeUnit.SECONDS)
            try {
                val bytes = buffer.firstOrNull()?.data
                PhoneCallMirror.update(bytes?.let { PhoneCallState.fromBytes(it) })
            } finally {
                buffer.release()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No phone, or the Data Layer is unavailable: Home simply offers no "Move here".
            Log.d(TAG, "Phone call not read: ${e.javaClass.simpleName}")
        }
    }

    /** Best effort: Home shows no forwarding state until the PBX answers. */
    private suspend fun loadForwarding() = withContext(Dispatchers.IO) {
        try {
            val app = getApplication<Application>()
            val repo = SelfServiceRepository(WatchApi.client(app), WatchApi.auth(app))
            forwarding.value = ForwardingSummary.of(repo.features().doNotDisturb, repo.forwards())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Forwarding not read: ${e.javaClass.simpleName}")
        }
    }

    private fun unreadVoicemail(): Int {
        val app = getApplication<Application>()
        return WatchVoicemailRepository(WatchApi.client(app), WatchApi.auth(app)).unreadCount()
    }

    private fun loadRecents(): List<RecentCall> {
        val app = getApplication<Application>()
        val repo = SelfServiceRepository(WatchApi.client(app), WatchApi.auth(app))
        val own = WatchAccountStore(app).extensionId().orEmpty()
        val calls = repo.serverCalls(limit = 50)
        return Recents.from(calls, own, PhoneRecents.outcomes(app, calls))
    }

    private companion object {
        const val TAG = "HomeViewModel"
        const val DATA_LAYER_WAIT_SECONDS = 3L
        val ONLINE = setOf(WatchLineStatus.READY, WatchLineStatus.WAITING_FOR_PUSH, WatchLineStatus.NOT_REGISTERED)
    }
}
