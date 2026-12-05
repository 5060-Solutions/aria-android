package com.solutions5060.aria.wear.call

import com.solutions5060.aria.originate.OriginatePush
import com.solutions5060.aria.originate.ReferOutcome
import uniffi.aria_mobile.CallState
import uniffi.aria_mobile.EndReason

enum class WatchCallDirection { INCOMING, OUTGOING }

/** Why a call on the watch ended; every one has words on the call screen. */
enum class WatchEndReason {
    HUNG_UP, REMOTE_HUNG_UP, DECLINED, ANSWERED_ELSEWHERE, CALLER_CANCELED, MOVED, BUSY, FAILED,
    NO_NETWORK, NO_MICROPHONE, ENGINE_UNAVAILABLE,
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
) {
    val isLive: Boolean get() = phase !is WatchCallPhase.Ended
}

sealed interface WatchCallEvent {
    data class Push(val push: CallPush) : WatchCallEvent
    data class Dial(val destination: String, val callId: String) : WatchCallEvent
    data class Engine(val callId: String, val state: CallState, val endReason: EndReason?) : WatchCallEvent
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

    /** An originate REFER said to dial. */
    data class DialOut(val destination: String) : WatchCallEffect

    /** "Couldn't connect on the watch. Talk on your phone?" for [destination]. */
    data class OfferOtherMode(val destination: String, val reason: WatchEndReason) : WatchCallEffect
    data class PostMissed(val remote: String, val remoteName: String?) : WatchCallEffect
    data object StartForeground : WatchCallEffect
    data object StopForeground : WatchCallEffect
}

data class WatchCallUpdate(val call: WatchCall?, val effects: List<WatchCallEffect>)
