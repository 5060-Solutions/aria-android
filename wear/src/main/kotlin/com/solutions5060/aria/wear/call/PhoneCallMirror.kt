package com.solutions5060.aria.wear.call

import com.solutions5060.aria.watch.PhoneCallState
import com.solutions5060.aria.watch.WatchCallTake
import com.solutions5060.aria.wear.WatchScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The call the paired phone has now, as it last said over the Data Layer; Home offers "Move here" for it.
 * The phone rewrites it every minute while the call is up: one it stopped rewriting (its app died
 * mid-call) is dropped after [PhoneCallState.STALE_AFTER_MS].
 */
object PhoneCallMirror {
    private val _state = MutableStateFlow<PhoneCallState?>(null)
    val state: StateFlow<PhoneCallState?> = _state.asStateFlow()

    private var expiry: Job? = null

    fun update(state: PhoneCallState?, nowMillis: Long = System.currentTimeMillis()) {
        val live = state?.takeIf { it.active && !it.remoteNumber.isNullOrBlank() && it.isFresh(nowMillis) }
        synchronized(this) {
            _state.value = live
            expiry?.cancel()
            val updated = live?.updatedAtMillis ?: return
            expiry = WatchScope.scope.launch {
                delay(updated + PhoneCallState.STALE_AFTER_MS - nowMillis + 1)
                _state.compareAndSet(live, null)
            }
        }
    }

    /** "Move here" for the phone's call, or null when it has none. */
    fun take(nowMillis: Long = System.currentTimeMillis()): WatchCallTake? =
        _state.value?.takeIf { it.isFresh(nowMillis) }?.let { call ->
            WatchCallTake(call.callId, call.remoteNumber ?: return null, call.name, call.startedAtMillis, call.deviceLabel)
        }
}
