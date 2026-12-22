package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.MoveDecision
import com.solutions5060.aria.originate.OriginatePush
import com.solutions5060.aria.originate.ReferOutcome
import uniffi.aria_mobile.CallState
import uniffi.aria_mobile.CancelReason
import uniffi.aria_mobile.EndReason

enum class WatchCallDirection { INCOMING, OUTGOING }

/** Why a call on the watch ended; every one has words on the call screen. */
enum class WatchEndReason {
    HUNG_UP, REMOTE_HUNG_UP, DECLINED, ANSWERED_ELSEWHERE, CALLER_CANCELED, MOVED, BUSY, FAILED,
    NO_NETWORK, NO_MICROPHONE, ENGINE_UNAVAILABLE,

    /** A call moved here whose audio never connected here: the PBX left it on the device it came from. */
    STAYED_ELSEWHERE,
}

sealed interface WatchCallPhase {
    data object Ringing : WatchCallPhase
    data object Dialing : WatchCallPhase
    data object Connecting : WatchCallPhase
    data object Active : WatchCallPhase
    data object Held : WatchCallPhase
    data class Ended(val reason: WatchEndReason) : WatchCallPhase
}

/** The one call the watch handles at a time. */
data class WatchCall(
    val key: String,
    /** The engine's id: chosen before dialing, or `incoming-<token>` for a pushed call. */
    val callId: String?,
    val callToken: String?,
    /** The far party as a number or SIP user part (no `sip:` and no host). */
    val remote: String,
    val remoteName: String?,
    val direction: WatchCallDirection,
    val phase: WatchCallPhase,
    val muted: Boolean = false,
    val connectedAtElapsed: Long? = null,
    /** Set on a ring that is the PBX starting a call the user placed from another device. */
    val originate: OriginatePush? = null,
    val sipCallId: String? = null,
    /**
     * Set while the call is a move of one of the user's calls to the watch: the device it is
     * moving from, or "" when that is not known. Rings as "Moving call from …" or, once answered
     * here, shows "Moved from …".
     */
    val movingFrom: String? = null,
    /** True when the watch asked for this move itself and answered it with no ring. */
    val movedHere: Boolean = false,
    /** When the call began on the other device (epoch milliseconds), for "Already 1:27 in". */
    val originalStartMillis: Long? = null,
    /**
     * The PBX is ringing the user's own call back after a move failed (`X-Aria-Returning`): the
     * caller is the far party, and the ring says "Your call is coming back".
     */
    val returning: Boolean = false,
    /** Only this number can be displayed or looked up. Keep [remote] for call control. */
    val visibleNumber: String? = remote,
) {
    val isLive: Boolean get() = phase !is WatchCallPhase.Ended
}

sealed interface WatchCallEvent {
    /** A call push; [move] is what [com.solutions5060.aria.move.CallMovePolicy] decided for its move id. */
    data class Push(val push: CallPush, val move: MoveDecision = MoveDecision.Ring) : WatchCallEvent

    /** The engine's offer for [callToken] carried a move id the push did not: [move] is the decision for it. */
    data class MoveOffer(val callToken: String, val move: MoveDecision, val movingFrom: String?) : WatchCallEvent
    data class Dial(val destination: String, val callId: String) : WatchCallEvent
    /**
     * The engine's state for [callId]. On an `Ended` ring, [cancelReason] says why the PBX canceled it
     * (another device or person answered, or a round of a call coming back ended).
     */
    data class Engine(
        val callId: String,
        val state: CallState,
        val endReason: EndReason?,
        val cancelReason: CancelReason? = null,
    ) : WatchCallEvent
    data object Answer : WatchCallEvent
    data object Decline : WatchCallEvent
    data object Hangup : WatchCallEvent
    data class Muted(val muted: Boolean) : WatchCallEvent
    data class Hold(val on: Boolean) : WatchCallEvent
    data class Failed(val reason: WatchEndReason) : WatchCallEvent
    data class Refer(val outcome: ReferOutcome) : WatchCallEvent
    data class MovedTo(val label: String) : WatchCallEvent
}

sealed interface WatchCallEffect {
    data class ShowIncoming(val call: WatchCall) : WatchCallEffect
    data object StopRinging : WatchCallEffect
    data class RejectBusy(val callToken: String) : WatchCallEffect

    /** The move the watch asked for has arrived: answer it with no ring and show the call. */
    data class AcceptMove(val call: WatchCall) : WatchCallEffect

    /** An originate REFER said to dial. */
    data class DialOut(val destination: String) : WatchCallEffect

    /** "Couldn't connect on the watch. Talk on your phone?" for [destination]. */
    data class OfferOtherMode(val destination: String, val reason: WatchEndReason) : WatchCallEffect
    /** "Missed call" from [remote]. A [returning] call's rounds post it once per far party (see [ReturningMissedNotices]). */
    /** [onAnotherCall]: turned away busy while the user was on another call, so whether someone else answered is unknown. */
    data class PostMissed(
        val remote: String,
        val remoteName: String?,
        val returning: Boolean = false,
        val onAnotherCall: Boolean = false,
        val visibleNumber: String? = remote,
    ) : WatchCallEffect
    /** A call coming back from [remote] was answered (here or elsewhere): its next unanswered return is a new miss. */
    data class ReleaseMissed(val remote: String) : WatchCallEffect
    data object StartForeground : WatchCallEffect
    data object StopForeground : WatchCallEffect
}

data class WatchCallUpdate(val call: WatchCall?, val effects: List<WatchCallEffect>)

/**
 * One "Missed call" notice per far party for a call coming back (`X-Aria-Returning`): the PBX rings it
 * again every 30 s until answered (`Reason: SIP;cause=480` ends each round), and each unanswered round
 * would otherwise post one more.
 */
object ReturningMissedNotices {
    const val WINDOW_MS = 10 * 60 * 1000L
    private val last = HashMap<String, Long>()

    /** Whether to post the notice for [remote] now: once per [WINDOW_MS] for the same party. */
    @Synchronized
    fun claim(remote: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        last.entries.removeAll { nowMillis - it.value >= WINDOW_MS }
        if (last.containsKey(remote)) return false
        last[remote] = nowMillis
        return true
    }

    /** The call coming back from [remote] was answered: the next unanswered return is a new miss. */
    @Synchronized
    fun release(remote: String) {
        last.remove(remote)
    }

    @Synchronized
    internal fun clear() = last.clear()
}
