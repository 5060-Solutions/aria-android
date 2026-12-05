package com.solutions5060.aria.wear.forwarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.pbx.CallForward
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.pbx.SelfServiceRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [dnd] is null until loaded. [error] is null when fine; an empty string means a failure
 * the PBX gave no reason for (the screen words it), otherwise it is the PBX's own message.
 */
data class ForwardingUiState(
    val dnd: Boolean? = null,
    val forwards: List<CallForward> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
)

class ForwardingViewModel(
    private val repository: SelfServiceRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _state = MutableStateFlow(ForwardingUiState())
    val state: StateFlow<ForwardingUiState> = _state.asStateFlow()

    /** Loads Do Not Disturb and the forwards; the screen calls this when shown, nothing polls. */
    fun refresh() = launchWork {
        val dnd = withContext(io) { repository.features().doNotDisturb }
        val forwards = withContext(io) { repository.forwards() }
        _state.value = _state.value.copy(dnd = dnd, forwards = forwards)
    }

    /** The switch only moves once the PBX accepted the change. */
    fun setDnd(on: Boolean) = launchWork {
        withContext(io) { repository.setDoNotDisturb(on) }
        _state.value = _state.value.copy(dnd = on)
    }

    /** Turning on or off keeps the saved destination and ring time. Without a destination there is nothing to save yet. */
    fun setEnabled(type: ForwardType, enabled: Boolean) {
        val existing = forwardOf(type)
        if (existing == null || ForwardingRules.needsDestination(existing, enabled)) return
        save(type, existing, existing.destination, existing.ringTimeoutSecs, enabled)
    }

    /** Saves [destination] and turns the forward on; a new forward gets the default ring time. */
    fun setDestination(type: ForwardType, destination: String) {
        // The repository deletes a forward on an empty destination; that is not what picking one means.
        if (destination.isBlank()) return
        val existing = forwardOf(type)
        save(type, existing, destination, existing?.ringTimeoutSecs ?: ForwardingRules.DEFAULT_RING_TIMEOUT_SECS, true)
    }

    private fun forwardOf(type: ForwardType) = _state.value.forwards.firstOrNull { it.type == type }

    private fun save(type: ForwardType, existing: CallForward?, destination: String, ringTimeoutSecs: Int, enabled: Boolean) = launchWork {
        val saved = withContext(io) { repository.saveForward(type, existing, destination, ringTimeoutSecs, enabled) }
        val rest = _state.value.forwards.filterNot { it.type == type }
        _state.value = _state.value.copy(forwards = if (saved != null) rest + saved else rest)
    }

    private fun launchWork(block: suspend () -> Unit) {
        _state.value = _state.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                block()
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message.orEmpty())
            } finally {
                _state.value = _state.value.copy(busy = false)
            }
        }
    }
}
