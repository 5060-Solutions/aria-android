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

enum class SetupAsk {
    IDLE, SENDING, CHECK_PHONE, OPEN_PHONE, NO_PHONE,
    NEEDS_APP, OPENING_PLAY, PLAY_OPENED, PLAY_FAILED, LINK_ERROR,
}

/** A connected phone can have an old Aria release without the watch capability. */
data class SetupPhone(val id: String, val supportsSetup: Boolean)

/**
 * Looking for a phone has no side effects. The watch only sends an empty setup
 * request on a tap. Only the phone can authorize and send an account.
 */
class WatchSetupAsker(
    private val findPhone: suspend () -> SetupPhone?,
    private val send: suspend (nodeId: String, path: String, bytes: ByteArray) -> Unit,
    private val openPlay: suspend (nodeId: String) -> Unit,
    private val answerTimeoutMillis: Long = 10_000L,
) {
    private val _state = MutableStateFlow(SetupAsk.IDLE)
    val state: StateFlow<SetupAsk> = _state.asStateFlow()
    private class Request(val node: String, val reply: CompletableDeferred<Unit> = CompletableDeferred())
    private var request: Request? = null
    private var revision = 0L
    private var busy = false
    private var refreshPending = false
    private var currentPhone: SetupPhone? = null

    /** A slow discovery from a previous resume must not replace a newer result or a phone answer. */
    suspend fun refresh() {
        val check = synchronized(this) {
            if (busy) {
                refreshPending = true
                return
            }
            ++revision
        }
        val phone = try {
            findPhone()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            synchronized(this) {
                if (revision == check) {
                    request = null
                    currentPhone = null
                    _state.value = SetupAsk.LINK_ERROR
                }
            }
            return
        }
        synchronized(this) {
            if (revision != check) return
            val previous = currentPhone
            val same = phone != null && phone.id == previous?.id
            // Uninstalling Aria leaves the same phone connected, but invalidates
            // its notification. A fresh install can answer before it advertises.
            val removed = same && previous?.supportsSetup == true && phone?.supportsSetup == false
            currentPhone = phone
            if (!same || removed) request = null
            val old = _state.value
            _state.value = when {
                phone == null -> SetupAsk.NO_PHONE
                removed -> SetupAsk.NEEDS_APP
                same && old in setOf(SetupAsk.OPEN_PHONE, SetupAsk.CHECK_PHONE) -> old
                phone.supportsSetup -> SetupAsk.IDLE
                same && old in setOf(SetupAsk.PLAY_OPENED, SetupAsk.PLAY_FAILED) -> old
                else -> SetupAsk.NEEDS_APP
            }
        }
    }

    /** A discovery can complete between drawing the button and handling a tap.
     * A tap on Set up must never open Play, or vice versa. */
    suspend fun ask(displayed: SetupAsk) {
        val store = synchronized(this) {
            if (busy || _state.value != displayed) return
            busy = true
            revision++
            request = null
            val install = displayed == SetupAsk.NEEDS_APP
            _state.value = if (install) SetupAsk.OPENING_PLAY else SetupAsk.SENDING
            install
        }
        try {
            val phone = try {
                findPhone()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.value = SetupAsk.LINK_ERROR
                return
            }
            if (phone == null) {
                _state.value = SetupAsk.NO_PHONE
                return
            }
            if (store && (phone.supportsSetup || currentPhone?.id != phone.id)) {
                _state.value = if (phone.supportsSetup) SetupAsk.IDLE else SetupAsk.NEEDS_APP
                currentPhone = phone
                return
            }
            currentPhone = phone
            if (store) {
                _state.value = try {
                    openPlay(phone.id)
                    SetupAsk.PLAY_OPENED
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    SetupAsk.PLAY_FAILED
                }
                return
            }
            // A newly installed app may receive messages before its capability propagates.
            // Never send settings, credentials or an account to an unconfirmed node.
            val pending = Request(phone.id)
            synchronized(this) { request = pending }
            try {
                send(phone.id, WatchPaths.SETUP_REQUEST, ByteArray(0))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                synchronized(this) {
                    if (request === pending) {
                        request = null
                        _state.value = if (phone.supportsSetup) SetupAsk.NO_PHONE else SetupAsk.NEEDS_APP
                    }
                }
                return
            }
            val timeout = if (phone.supportsSetup) answerTimeoutMillis else minOf(3_000L, answerTimeoutMillis)
            withTimeoutOrNull(timeout) { pending.reply.await() }
            synchronized(this) {
                if (request === pending) {
                    // A confirmed phone can always use Settings. A missing or old app needs Play.
                    _state.value = if (phone.supportsSetup) SetupAsk.OPEN_PHONE else SetupAsk.NEEDS_APP
                }
            }
        } catch (e: CancellationException) {
            synchronized(this) {
                request = null
                _state.value = if (store) SetupAsk.NEEDS_APP else SetupAsk.IDLE
            }
            throw e
        } finally {
            val checkAgain = synchronized(this) {
                busy = false
                refreshPending.also { refreshPending = false }
            }
            // The phone may have installed Aria while its Play listing was opening.
            if (checkAgain) refresh()
        }
    }

    /** Accept one answer from the requested phone, including one that arrives after a timeout. */
    @Synchronized
    fun onAnswer(nodeId: String, answer: WatchSetupAnswer) {
        val pending = request?.takeIf { it.node == nodeId } ?: return
        revision++
        request = null
        _state.value = when (answer) {
            WatchSetupAnswer.NOTIFIED -> SetupAsk.CHECK_PHONE
            WatchSetupAnswer.OPEN_PHONE -> SetupAsk.OPEN_PHONE
        }
        pending.reply.complete(Unit)
    }
}

/** One coordinator shared by the visible screen and the Data Layer service. */
object WatchSetup {
    @Volatile
    private var instance: WatchSetupAsker? = null

    /** A later sign-out starts a fresh setup, even if an old phone answers late. */
    @Synchronized
    fun paired() {
        instance = null
    }

    fun asker(context: Context): WatchSetupAsker {
        val app = context.applicationContext
        return instance ?: synchronized(this) {
            instance ?: WatchSetupAsker(
                findPhone = { withContext(Dispatchers.IO) { WatchPhoneLink.findSetupPhone(app) } },
                send = { node, path, bytes ->
                    withContext(Dispatchers.IO) { WatchPhoneLink.send(app, node, path, bytes) }
                },
                openPlay = { node -> withContext(Dispatchers.IO) { WatchPhoneLink.openPhoneListing(app, node) } },
            ).also { instance = it }
        }
    }
}
