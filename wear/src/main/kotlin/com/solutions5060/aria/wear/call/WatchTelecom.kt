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

/**
 * The watch's call in the system's call list, through Jetpack Telecom, so the
 * system knows a call is up (audio focus, other apps' calls, the watch's own
 * call controls). A watch without Telecom still calls: every step here is
 * best effort and a failure only loses the system integration.
 */
class WatchTelecom(context: Context) {
    private val appContext = context.applicationContext
    private val manager by lazy { CallsManager(appContext) }

    @Volatile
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

    /**
     * Adds [call]; may suspend for as long as Telecom tracks it, so run it in its own job. The callbacks are
     * the system (or a paired device) asking: answer, end, resume, hold.
     */
    suspend fun addCall(
        call: WatchCall,
        onAnswer: suspend () -> Unit,
        onDisconnect: suspend () -> Unit,
        onSetActive: suspend () -> Unit,
        onSetInactive: suspend () -> Unit,
    ) {
        control = null
        register()
        if (!registered) return
        val attributes = CallAttributesCompat(
            displayName = call.remoteName ?: call.remote,
            address = Uri.fromParts("sip", call.remote, null),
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
                control = this
            }
        } catch (e: CancellationException) {
            control = null
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Telecom did not take the call: ${e.javaClass.simpleName}")
            control = null
        }
    }

    /** The user answered the incoming call on the watch. */
    suspend fun answer() {
        val scope = control ?: return
        runCatching { scope.answer(CallAttributesCompat.CALL_TYPE_AUDIO_CALL) }
    }

    /** The call connected (answered here or by the far end). */
    suspend fun setActive() {
        val scope = control ?: return
        runCatching { scope.setActive() }
    }

    suspend fun setInactive() {
        val scope = control ?: return
        runCatching { scope.setInactive() }
    }

    /** The call is over; [cause] is one of [DisconnectCause]'s codes. */
    suspend fun disconnect(cause: Int) {
        val scope = control ?: return
        runCatching { scope.disconnect(DisconnectCause(cause)) }
        control = null
    }

    private companion object {
        const val TAG = "WatchTelecom"
    }
}
