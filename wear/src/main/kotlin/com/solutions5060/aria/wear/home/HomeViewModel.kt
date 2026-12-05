package com.solutions5060.aria.wear.home

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.pbx.SelfServiceRepository
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.voicemail.VoicemailJson
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.glance.GlanceStore
import com.solutions5060.aria.wear.glance.PrefsGlanceStore
import com.solutions5060.aria.wear.glance.WatchGlance
import com.solutions5060.aria.wear.recents.Recents
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.status.WatchStatus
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
            val voicemail = withContext(Dispatchers.IO) { attempt("voicemail") { unreadVoicemail() } }
            val missed = withContext(Dispatchers.IO) { attempt("missed calls") { missedCalls() } }
            // A failed fetch keeps the saved count rather than showing a false zero.
            val next = glanceStore.load().copy(
                unreadVoicemail = voicemail ?: glanceStore.load().unreadVoicemail,
                missedCalls = missed ?: glanceStore.load().missedCalls,
            )
            glanceStore.save(next)
            glance.value = next
        }
    }

    private fun unreadVoicemail(): Int {
        val app = getApplication<Application>()
        val client = WatchApi.client(app)
        val auth = WatchApi.auth(app)
        return auth.withAuth { jwt ->
            val boxId = VoicemailJson.parseBoxId(client.voicemailBox(jwt, auth.extensionId()))
            VoicemailJson.parseMessages(client.voicemailMessages(jwt, boxId)).count { !it.read }
        }
    }

    private fun missedCalls(): Int {
        val app = getApplication<Application>()
        val repo = SelfServiceRepository(WatchApi.client(app), WatchApi.auth(app))
        val own = WatchAccountStore(app).extensionId().orEmpty()
        val recents = Recents.from(repo.serverCalls(limit = 50), own)
        return Recents.missedSince(recents, glanceStore.recentsSeenAt)
    }

    private fun <T> attempt(what: String, block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        Log.w(TAG, "Glance $what failed: ${e.javaClass.simpleName}")
        null
    }

    private companion object {
        const val TAG = "HomeViewModel"
        val ONLINE = setOf(WatchLineStatus.READY, WatchLineStatus.NOT_REGISTERED)
    }
}
