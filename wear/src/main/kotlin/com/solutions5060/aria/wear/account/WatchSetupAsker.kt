package com.solutions5060.aria.wear.account

import android.content.Context
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.watch.WatchSetupAnswer
import com.solutions5060.aria.wear.service.WatchPhoneLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Where the watch's "Set up" request stands, for the "Set up on your phone" screen. */
enum class SetupAsk {
    IDLE,
    SENDING,

    /** The phone shows "Set up Aria on your watch?". */
    CHECK_PHONE,

    /** The phone could not show it (signed out, notifications off, or an older app): open Aria there. */
    OPEN_PHONE,

    /** No phone with Aria is in reach. */
    NO_PHONE,
}

/**
 * Asks the phone to offer setup. The phone only posts a notification; the
 * watch is paired when the user taps it there, never from here.
 */
class WatchSetupAsker(
    private val phoneNode: suspend () -> String?,
    private val send: suspend (nodeId: String, path: String, bytes: ByteArray) -> Unit,
    private val answerTimeoutMillis: Long = 10_000L,
) {
    private val _state = MutableStateFlow(SetupAsk.IDLE)
    val state: StateFlow<SetupAsk> = _state.asStateFlow()

    @Volatile
    private var waiting: CompletableDeferred<WatchSetupAnswer>? = null

    @Volatile
    private var asked = false

    suspend fun ask() {
        if (_state.value == SetupAsk.SENDING) return
        _state.value = SetupAsk.SENDING
        try {
            askOnce()
        } finally {
            // Canceled mid-wait (the screen went away): leave the button usable again.
            if (_state.value == SetupAsk.SENDING) {
                waiting = null
                _state.value = SetupAsk.IDLE
            }
        }
    }

    private suspend fun askOnce() {
        val node = try {
            phoneNode()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
        if (node == null) {
            _state.value = SetupAsk.NO_PHONE
            return
        }
        val answer = CompletableDeferred<WatchSetupAnswer>()
        waiting = answer
        asked = true
        try {
            send(node, WatchPaths.SETUP_REQUEST, ByteArray(0))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            waiting = null
            _state.value = SetupAsk.NO_PHONE
            return
        }
        val got = withTimeoutOrNull(answerTimeoutMillis) { answer.await() }
        if (waiting === answer) waiting = null
        _state.value = stateFor(got ?: WatchSetupAnswer.OPEN_PHONE)
    }

    /** The phone's answer; one that comes after the timeout still updates the screen. */
    fun onAnswer(answer: WatchSetupAnswer) {
        val pending = waiting
        if (pending != null) {
            pending.complete(answer)
        } else if (asked) {
            _state.value = stateFor(answer)
        }
    }

    private fun stateFor(answer: WatchSetupAnswer) = when (answer) {
        WatchSetupAnswer.NOTIFIED -> SetupAsk.CHECK_PHONE
        WatchSetupAnswer.OPEN_PHONE -> SetupAsk.OPEN_PHONE
    }
}

/** The process-wide [WatchSetupAsker], over the Data Layer to the phone app (capability `aria_phone_app`). */
object WatchSetup {
    @Volatile
    private var instance: WatchSetupAsker? = null

    fun asker(context: Context): WatchSetupAsker {
        val appContext = context.applicationContext
        return instance ?: synchronized(this) {
            instance ?: WatchSetupAsker(
                phoneNode = {
                    withContext(Dispatchers.IO) {
                        WatchPhoneLink.phoneNodeId(appContext)
                    }
                },
                send = { node, path, bytes ->
                    withContext(Dispatchers.IO) {
                        WatchPhoneLink.send(appContext, node, path, bytes)
                    }
                },
            ).also { instance = it }
        }
    }
}
