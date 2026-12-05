package com.solutions5060.aria.wear.home

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.pbx.SelfServiceRepository
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.glance.GlanceRefresher
import com.solutions5060.aria.wear.glance.GlanceStore
import com.solutions5060.aria.wear.glance.GlanceUpdates
import com.solutions5060.aria.wear.glance.PrefsGlanceStore
import com.solutions5060.aria.wear.glance.WatchGlance
import com.solutions5060.aria.wear.recents.Recents
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.status.WatchStatus
import com.solutions5060.aria.wear.voicemail.WatchVoicemailRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeState(val status: WatchLineStatus, val glance: WatchGlance)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val glanceStore: GlanceStore = PrefsGlanceStore(app)
    private val glance = MutableStateFlow(glanceStore.load())

    val state: StateFlow<HomeState> = combine(WatchStatus.current, glance, ::HomeState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState(WatchStatus.current.value, glance.value))

    /** Reads the line status and the saved glance, then refreshes the counts once; nothing polls. */
    fun refresh() {
        val app = getApplication<Application>()
        WatchStatus.refresh(app)
        glance.value = glanceStore.load()
        if (WatchStatus.current.value !in ONLINE) return
        viewModelScope.launch {
            val next = withContext(Dispatchers.IO) {
                GlanceRefresher(
                    store = glanceStore,
                    unreadVoicemail = ::unreadVoicemail,
                    missedSince = ::missedCalls,
                    // Messages are counted when the Messages screen loads.
                    unreadMessages = { glanceStore.load().unreadMessages },
                    onChanged = { GlanceUpdates.request(app) },
                    onPartFailed = { part, e -> Log.w(TAG, "Glance $part failed: ${e.javaClass.simpleName}") },
                ).refresh()
            }
            glance.value = next
        }
    }

    private fun unreadVoicemail(): Int {
        val app = getApplication<Application>()
        return WatchVoicemailRepository(WatchApi.client(app), WatchApi.auth(app)).unreadCount()
    }

    private fun missedCalls(since: String?): Int {
        val app = getApplication<Application>()
        val repo = SelfServiceRepository(WatchApi.client(app), WatchApi.auth(app))
        val own = WatchAccountStore(app).extensionId().orEmpty()
        val recents = Recents.from(repo.serverCalls(limit = 50), own)
        return Recents.missedSince(recents, since)
    }

    private companion object {
        const val TAG = "HomeViewModel"
        val ONLINE = setOf(WatchLineStatus.READY, WatchLineStatus.NOT_REGISTERED)
    }
}
