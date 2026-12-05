package com.solutions5060.aria.wear.voicemail

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.voicemail.VoicemailMessage
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.glance.GlanceStore
import com.solutions5060.aria.wear.glance.GlanceUpdates
import com.solutions5060.aria.wear.glance.PrefsGlanceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface VoicemailState {
    data object Loading : VoicemailState
    data class Loaded(val messages: List<VoicemailMessage>) : VoicemailState
    data object NoBox : VoicemailState
    data class Failed(val message: String) : VoicemailState
}

class VoicemailViewModel(app: Application) : AndroidViewModel(app) {
    private val glanceStore: GlanceStore = PrefsGlanceStore(app)
    private val repository by lazy { WatchVoicemailRepository(WatchApi.client(app), WatchApi.auth(app)) }
    private val _state = MutableStateFlow<VoicemailState>(VoicemailState.Loading)
    val state: StateFlow<VoicemailState> = _state.asStateFlow()

    /** Loads the messages; the screen calls this when it is shown, nothing polls. */
    fun refresh() {
        if (_state.value !is VoicemailState.Loaded) _state.value = VoicemailState.Loading
        viewModelScope.launch {
            _state.value = try {
                val messages = withContext(Dispatchers.IO) { repository.messages() }
                saveUnread(messages)
                VoicemailState.Loaded(messages)
            } catch (_: NoVoicemailBoxException) {
                VoicemailState.NoBox
            } catch (e: Exception) {
                Log.w(TAG, "Voicemail failed: ${e.javaClass.simpleName}")
                VoicemailState.Failed(e.message.orEmpty())
            }
        }
    }

    /** Opening a message marks it read: the list and the Home count follow at once, the PBX call follows after. */
    fun markRead(id: String) {
        val loaded = _state.value as? VoicemailState.Loaded ?: return
        if (loaded.messages.none { it.id == id && !it.read }) return
        val next = loaded.messages.map { if (it.id == id) it.copy(read = true) else it }
        _state.value = VoicemailState.Loaded(next)
        saveUnread(next)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repository.markRead(id) }
            } catch (e: Exception) {
                Log.w(TAG, "Mark read failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Deletes on the PBX, then drops the message from the list; [onDone] says whether it worked. */
    fun delete(id: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = try {
                withContext(Dispatchers.IO) { repository.delete(id) }
                true
            } catch (e: Exception) {
                Log.w(TAG, "Delete failed: ${e.javaClass.simpleName}")
                false
            }
            if (ok) {
                val loaded = _state.value as? VoicemailState.Loaded
                if (loaded != null) {
                    val next = loaded.messages.filterNot { it.id == id }
                    _state.value = VoicemailState.Loaded(next)
                    saveUnread(next)
                }
            }
            onDone(ok)
        }
    }

    /** Fetches the streaming URL for [id]; [onUrl] gets null when the PBX refused. */
    fun audioUrl(id: String, onUrl: (String?) -> Unit) {
        viewModelScope.launch {
            val url = try {
                withContext(Dispatchers.IO) { repository.audioUrl(id) }
            } catch (e: Exception) {
                Log.w(TAG, "Audio grant failed: ${e.javaClass.simpleName}")
                null
            }
            onUrl(url)
        }
    }

    private fun saveUnread(messages: List<VoicemailMessage>) {
        glanceStore.save(glanceStore.load().copy(unreadVoicemail = messages.count { !it.read }))
        GlanceUpdates.request(getApplication())
    }

    private companion object {
        const val TAG = "VoicemailViewModel"
    }
}
