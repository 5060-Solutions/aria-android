package com.solutions5060.aria.wear.recents

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.pbx.SelfServiceRepository
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.glance.GlanceStore
import com.solutions5060.aria.wear.glance.update
import com.solutions5060.aria.wear.glance.PrefsGlanceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.OffsetDateTime

sealed interface RecentsState {
    data object Loading : RecentsState
    data class Loaded(val calls: List<RecentCall>) : RecentsState
    data class Failed(val message: String) : RecentsState
}

class RecentsViewModel(app: Application) : AndroidViewModel(app) {
    private val glanceStore: GlanceStore = PrefsGlanceStore(app)
    private val _state = MutableStateFlow<RecentsState>(RecentsState.Loading)
    val state: StateFlow<RecentsState> = _state.asStateFlow()

    /** Loads the call list; the screen calls this when it is shown, nothing polls. */
    fun refresh() {
        _state.value = RecentsState.Loading
        viewModelScope.launch {
            _state.value = try {
                val calls = withContext(Dispatchers.IO) { load() }
                markSeen(calls)
                RecentsState.Loaded(calls)
            } catch (e: Exception) {
                Log.w(TAG, "Recents failed: ${e.javaClass.simpleName}")
                RecentsState.Failed(e.message.orEmpty())
            }
        }
    }

    private fun load(): List<RecentCall> {
        val app = getApplication<Application>()
        val repo = SelfServiceRepository(WatchApi.client(app), WatchApi.auth(app))
        val own = WatchAccountStore(app).extensionId().orEmpty()
        val calls = repo.serverCalls(limit = LIMIT)
        return Recents.from(calls, own, PhoneRecents.outcomes(app, calls))
    }

    /** Opening the list means the missed calls were seen. */
    private fun markSeen(calls: List<RecentCall>) {
        val newest = calls.map { it.startedAt }.maxWithOrNull(compareBy { instant(it) }) ?: return
        glanceStore.recentsSeenAt = newest
        glanceStore.update(getApplication()) { it.copy(missedCalls = 0) }
    }

    private fun instant(iso: String) = try {
        OffsetDateTime.parse(iso).toInstant()
    } catch (_: java.time.format.DateTimeParseException) {
        java.time.Instant.EPOCH
    }

    private companion object {
        const val TAG = "RecentsViewModel"
        const val LIMIT = 50
    }
}
