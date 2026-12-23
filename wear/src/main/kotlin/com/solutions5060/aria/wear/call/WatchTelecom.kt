package com.solutions5060.aria.wear.call

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.telecom.DisconnectCause
import android.util.Log
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The watch's call in the system's call list, through Jetpack Telecom, so the
 * system knows a call is up (audio focus, other apps' calls, the watch's own
 * call controls). A watch without Telecom still calls: every step here is
 * best effort and a failure only loses the system integration.
 */
class WatchTelecom(context: Context) {
    private val appContext = context.applicationContext
    private val manager by lazy { CallsManager(appContext) }

    /** Telecom's controls for the current call; guarded by [lock]. */
    private var control: CallControlScope? = null

    @Volatile
    private var registered = false

    private val available: Boolean
        get() = appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_TELECOM)

    fun register() {
        if (registered || !available) return
        try {
            manager.registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE)
            registered = true
        } catch (e: Exception) {
            Log.w(TAG, "Telecom registration failed: ${e.javaClass.simpleName}")
        }
    }

    /** A step asked for before Telecom handed over the call's controls; applied as soon as it does. */
    private sealed interface Step {
        data object Active : Step
        data object Inactive : Step
        data class Disconnect(val cause: Int) : Step
    }

    private val lock = Any()
    private var pendingAnswer = false
    private var pending: Step? = null

    /**
     * Adds [call]; may suspend for as long as Telecom tracks it, so run it in its own job. The callbacks are
     * the system (or a paired device) asking: answer, end, resume, hold. A step the app takes before
     * Telecom is ready (the call may even have ended already) is replayed then, so no call is left orphaned.
     */
    suspend fun addCall(
        call: WatchCall,
        onAnswer: suspend () -> Unit,
        onDisconnect: suspend () -> Unit,
        onSetActive: suspend () -> Unit,
        onSetInactive: suspend () -> Unit,
    ) {
        synchronized(lock) {
            control = null
            pendingAnswer = false
            pending = null
        }
        register()
        if (!registered) return
        val attributes = CallAttributesCompat(
            displayName = if (call.direction == WatchCallDirection.INCOMING) {
                IncomingCallNotification.title(appContext, call)
            } else {
                call.remoteName ?: call.remote
            },
            address = Uri.fromParts("sip", call.visibleNumber ?: "anonymous", null),
            direction = if (call.direction == WatchCallDirection.INCOMING) {
                CallAttributesCompat.DIRECTION_INCOMING
            } else {
                CallAttributesCompat.DIRECTION_OUTGOING
            },
            callType = CallAttributesCompat.CALL_TYPE_AUDIO_CALL,
            callCapabilities = CallAttributesCompat.SUPPORTS_SET_INACTIVE,
        )
        try {
            manager.addCall(
                attributes,
                onAnswer = { _ -> onAnswer() },
                onDisconnect = { _ -> onDisconnect() },
                onSetActive = { onSetActive() },
                onSetInactive = { onSetInactive() },
            ) {
                val scope = this
                val (answer, step) = synchronized(lock) {
                    control = scope
                    (pendingAnswer to pending).also {
                        pendingAnswer = false
                        pending = null
                    }
                }
                if (answer || step != null) {
                    launch {
                        when (step) {
                            is Step.Disconnect -> runCatching { scope.disconnect(DisconnectCause(step.cause)) }
                            else -> {
                                if (answer) runCatching { scope.answer(CallAttributesCompat.CALL_TYPE_AUDIO_CALL) }
                                when (step) {
                                    Step.Active -> runCatching { scope.setActive() }
                                    Step.Inactive -> runCatching { scope.setInactive() }
                                    else -> Unit
                                }
                            }
                        }
                        if (step is Step.Disconnect) synchronized(lock) { if (control === scope) control = null }
                    }
                }
            }
        } catch (e: CancellationException) {
            synchronized(lock) { control = null }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Telecom did not take the call: ${e.javaClass.simpleName}")
            synchronized(lock) { control = null }
        }
    }

    /** The user answered the incoming call on the watch. */
    suspend fun answer() {
        val scope = synchronized(lock) { control ?: run { pendingAnswer = true; null } } ?: return
        runCatching { scope.answer(CallAttributesCompat.CALL_TYPE_AUDIO_CALL) }
    }

    /** The call connected (answered here or by the far end). */
    suspend fun setActive() {
        val scope = controlOr(Step.Active) ?: return
        runCatching { scope.setActive() }
    }

    suspend fun setInactive() {
        val scope = controlOr(Step.Inactive) ?: return
        runCatching { scope.setInactive() }
    }

    /** The call is over; [cause] is one of [DisconnectCause]'s codes. */
    suspend fun disconnect(cause: Int) {
        val scope = synchronized(lock) {
            control.also {
                if (it == null) pending = Step.Disconnect(cause)
                control = null
            }
        } ?: return
        runCatching { scope.disconnect(DisconnectCause(cause)) }
    }

    /** The controls, or null after remembering [step] for when they arrive (a disconnect already asked for wins). */
    private fun controlOr(step: Step): CallControlScope? = synchronized(lock) {
        control ?: run {
            if (pending !is Step.Disconnect) pending = step
            null
        }
    }

    private companion object {
        const val TAG = "WatchTelecom"
    }
}
