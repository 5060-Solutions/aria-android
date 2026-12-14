package com.solutions5060.aria.wear.call

import com.solutions5060.aria.call.EndedBeforeOffer
import com.solutions5060.aria.move.CallMovePolicy
import com.solutions5060.aria.move.PendingMove
import com.solutions5060.aria.watch.WatchCallTake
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
     * (`CallFailed`) means the caller already hung up: a quiet missed call, unless the core
     * says the call ended before its offer was fetched and reports the `Ended` itself. Network
     * trouble keeps ringing (answering tries again). Anything else ends with a reason.
     * The watch's own move ([accepting]) has no ring and no Answer to try again: network
     * trouble ends it too.
     */
    fun pushFailure(callId: String, error: Throwable, accepting: Boolean = false): WatchCallEvent? = when {
        // The call ended before its offer was fetched: the core reports Ended with why (answered elsewhere,
        // or the caller gave up), and that ends the ring.
        EndedBeforeOffer.matches(error) -> null
        error is MobileException.CallFailed -> WatchCallEvent.Engine(callId, CallState.ENDED, EndReason.CALLER_CANCELLED)
        error is MobileException.NetworkException || error is MobileException.Timeout || error is IOException ->
            if (accepting) WatchCallEvent.Failed(WatchEndReason.NO_NETWORK) else null
        else -> WatchCallEvent.Failed(WatchEndReason.FAILED)
    }

    /**
     * Whether a move push should wait for the watch's own "Move here" request to come back:
     * the PBX can send its INVITE before the request's answer (the move id) reaches the watch.
     * Only a move of the call being pulled ([pulling], by its far party's number) waits, and
     * only while the request's id is not known yet; the pending move then decides as usual.
     */
    fun waitsForPull(moveId: String?, callerUri: String, pending: PendingMove?, pulling: WatchCallTake?): Boolean {
        if (moveId == null || pulling == null) return false
        if (pending?.moveId.equals(moveId, ignoreCase = true)) return false
        return CallMovePolicy.sameNumber(CallPush.number(callerUri), pulling.remoteNumber)
    }

    /** A call still being set up cannot go on without the call service; an answered one keeps going. */
    fun failsWithoutForeground(phase: WatchCallPhase): Boolean =
        phase == WatchCallPhase.Dialing || phase == WatchCallPhase.Connecting
}
