package com.solutions5060.aria.wear.call

import com.solutions5060.aria.watch.PhoneCallState
import com.solutions5060.aria.watch.WatchCallTake
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The call the paired phone has now, as it last said over the Data Layer; Home offers "Move here" for it. */
object PhoneCallMirror {
    private val _state = MutableStateFlow<PhoneCallState?>(null)
    val state: StateFlow<PhoneCallState?> = _state.asStateFlow()

    fun update(state: PhoneCallState?) {
        _state.value = state?.takeIf { it.active && !it.remoteNumber.isNullOrBlank() }
    }

    /** "Move here" for the phone's call, or null when it has none. */
    fun take(): WatchCallTake? = _state.value?.let { call ->
        WatchCallTake(call.callId, call.remoteNumber ?: return null, call.name, call.startedAtMillis, call.deviceLabel)
    }
}
