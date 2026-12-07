package com.solutions5060.aria.wear.forwarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.pbx.CallForward
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.pbx.SelfServiceException
import com.solutions5060.aria.pbx.SelfServiceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [dnd] is null until loaded. [error] is null when fine; an empty string means a failure
 * the PBX gave no reason for (the screen words it), otherwise it is the PBX's own message.
 */
/**
 * [dnd] is null until loaded. [error] is null when fine; an empty string means a failure
 * the PBX gave no reason for (the screen words it), otherwise it is the PBX's own message.
 * [loadFailed] says the last load did not complete: the screen offers a retry.
 */
data class ForwardingUiState(
    val dnd: Boolean? = null,
    val forwards: List<CallForward> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
    val loadFailed: Boolean = false,
)

class ForwardingViewModel(
    private val repository: SelfServiceRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _state = MutableStateFlow(ForwardingUiState())
    val state: StateFlow<ForwardingUiState> = _state.asStateFlow()

    /** One PBX change or load at a time, in the order asked: a late load never overwrites a save. */
    private val lock = Mutex()
    private var pending = 0

    /** Loads Do Not Disturb and the forwards; the screen calls this when shown, nothing polls. Each part loads on its own. */
    fun refresh() = launchWork(clearsError = false) {
        var failed = false
        try {
            val dnd = withContext(io) { repository.features().doNotDisturb }
            _state.update { it.copy(dnd = dnd) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
        try {
            val forwards = withContext(io) { repository.forwards() }
            _state.update { it.copy(forwards = forwards) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
        _state.update { it.copy(loadFailed = failed, error = if (failed) null else it.error) }
    }

    /** The switch only moves once the PBX accepted the change. */
    fun setDnd(on: Boolean) = launchWork {
        withContext(io) { repository.setDoNotDisturb(on) }
        _state.update { it.copy(dnd = on) }
    }

    /** Turning on or off keeps the saved destination and ring time. Without a destination there is nothing to save yet. */
    fun setEnabled(type: ForwardType, enabled: Boolean) = launchWork {
        val existing = forwardOf(type)
        if (existing != null && !ForwardingRules.needsDestination(existing, enabled)) {
            save(type, existing, existing.destination, existing.ringTimeoutSecs, enabled)
        }
    }

    /** Saves [destination] and turns the forward on; a new forward gets the default ring time. */
    fun setDestination(type: ForwardType, destination: String) {
        // The repository deletes a forward on an empty destination; that is not what picking one means.
        if (destination.isBlank()) return
        launchWork {
            // Read when the work runs, after any save ahead of it, so it updates rather than creates twice.
            val existing = forwardOf(type)
            save(type, existing, destination, existing?.ringTimeoutSecs ?: ForwardingRules.DEFAULT_RING_TIMEOUT_SECS, true)
        }
    }

    private fun forwardOf(type: ForwardType) = _state.value.forwards.firstOrNull { it.type == type }

    private suspend fun save(type: ForwardType, existing: CallForward?, destination: String, ringTimeoutSecs: Int, enabled: Boolean) {
        val saved = withContext(io) { repository.saveForward(type, existing, destination, ringTimeoutSecs, enabled) }
        _state.update { current ->
            val rest = current.forwards.filterNot { it.type == type }
            current.copy(forwards = if (saved != null) rest + saved else rest)
        }
    }

    private fun launchWork(clearsError: Boolean = true, block: suspend () -> Unit) {
        _state.update { it.copy(busy = true) }
        pending++
        viewModelScope.launch {
            lock.withLock {
                if (clearsError) _state.update { it.copy(error = null) }
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Only the PBX's own words are shown as they are; anything else the screen words in the user's language.
                    _state.update { it.copy(error = if (e is SelfServiceException) e.message.orEmpty() else "") }
                } finally {
                    pending--
                    _state.update { it.copy(busy = pending > 0) }
                }
            }
        }
    }
}
