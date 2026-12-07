package com.solutions5060.aria.wear.call

import java.io.IOException
import uniffi.aria_mobile.CallState
import uniffi.aria_mobile.EndReason
import uniffi.aria_mobile.MobileException

/** The call manager's engine-facing decisions, kept apart so they are testable without the native engine. */
object WatchCallSteps {

    /** The two engine calls an answer needs. */
    interface CallEngine {
        /** Accepts the pushed call and returns the engine's id for it. */
        fun accept(token: String): String
        fun hangup(callId: String)
    }

    /**
     * Accepts [token]. The engine refuses a hangup while an accept is in flight, so
     * when the user ended the call meanwhile (or it is no longer the call on the
     * watch), the accepted leg is hung up as soon as the accept returns: never a
     * caller connected to a watch with no call screen. True when the call is still wanted.
     */
    fun acceptOrHangUp(engine: CallEngine, token: String, stillWanted: () -> Boolean): Boolean {
        val callId = engine.accept(token)
        if (stillWanted()) return true
        try {
            engine.hangup(callId)
        } catch (_: Exception) {
            // Already gone on the engine's side: nothing left to end.
        }
        return false
    }

    /**
     * What a failed hand-off of the push to the engine means for the ring. No offer
     * (`CallFailed`) means the caller already hung up: a quiet missed call. Network
     * trouble keeps ringing (answering tries again). Anything else ends with a reason.
     */
    fun pushFailure(callId: String, error: Throwable): WatchCallEvent? = when (error) {
        is MobileException.CallFailed -> WatchCallEvent.Engine(callId, CallState.ENDED, EndReason.CALLER_CANCELLED)
        is MobileException.NetworkException, is MobileException.Timeout, is IOException -> null
        else -> WatchCallEvent.Failed(WatchEndReason.FAILED)
    }

    /** A call still being set up cannot go on without the call service; an answered one keeps going. */
    fun failsWithoutForeground(phase: WatchCallPhase): Boolean =
        phase == WatchCallPhase.Dialing || phase == WatchCallPhase.Connecting
}
