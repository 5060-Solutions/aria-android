package com.solutions5060.aria.wear.call

import com.solutions5060.aria.call.IncomingIdentity
import com.solutions5060.aria.move.MoveDecision
import com.solutions5060.aria.originate.ReferOutcome
import uniffi.aria_mobile.CallState
import uniffi.aria_mobile.CancelReason
import uniffi.aria_mobile.EndReason

/**
 * The watch's call state machine, kept pure so every transition is testable:
 * one call at a time, and every effect the call manager carries out is named
 * here. A failure always says why, and (unless the number is an emergency
 * number) offers the user's other devices.
 */
object WatchCallReducer {

    /** Reasons that are a failure of the watch, not of the call: the user is offered another device. */
    private val FAILURES = setOf(
        WatchEndReason.FAILED,
        WatchEndReason.NO_NETWORK,
        WatchEndReason.NO_MICROPHONE,
        WatchEndReason.ENGINE_UNAVAILABLE,
    )

    /** A ring that ended without the user taking it, and not because they or another device did. */
    private val MISSED = setOf(
        WatchEndReason.CALLER_CANCELED,
        WatchEndReason.REMOTE_HUNG_UP,
        WatchEndReason.FAILED,
        WatchEndReason.NO_NETWORK,
        WatchEndReason.ENGINE_UNAVAILABLE,
    )

    fun reduce(
        current: WatchCall?,
        event: WatchCallEvent,
        nowElapsed: Long,
        isEmergency: (String) -> Boolean,
    ): WatchCallUpdate {
        val same = WatchCallUpdate(current, emptyList())
        val live = current?.takeIf { it.isLive }
        return when (event) {
            is WatchCallEvent.Push -> push(current, live, event.push, event.move)
            is WatchCallEvent.MoveOffer -> moveOffer(live, event) ?: same
            is WatchCallEvent.Dial -> dial(current, live, event, isEmergency)
            is WatchCallEvent.Engine -> engine(live, event, nowElapsed, isEmergency) ?: same
            WatchCallEvent.Answer -> {
                if (live?.phase != WatchCallPhase.Ringing) return same
                val effects = mutableListOf<WatchCallEffect>(WatchCallEffect.StopRinging)
                // The originate leg is answered with no audio: no microphone service for it.
                if (live.originate == null) effects += WatchCallEffect.StartForeground
                WatchCallUpdate(live.copy(phase = WatchCallPhase.Connecting), effects)
            }
            WatchCallEvent.Decline ->
                if (live?.phase == WatchCallPhase.Ringing) end(live, WatchEndReason.DECLINED, isEmergency) else same
            WatchCallEvent.Hangup -> when (live?.phase) {
                null -> same
                WatchCallPhase.Ringing -> end(live, WatchEndReason.DECLINED, isEmergency)
                else -> end(live, WatchEndReason.HUNG_UP, isEmergency)
            }
            is WatchCallEvent.Muted ->
                if (live != null && live.phase != WatchCallPhase.Ringing) WatchCallUpdate(live.copy(muted = event.muted), emptyList()) else same
            is WatchCallEvent.Hold -> when (live?.phase) {
                WatchCallPhase.Active, WatchCallPhase.Held -> WatchCallUpdate(
                    live.copy(phase = if (event.on) WatchCallPhase.Held else WatchCallPhase.Active),
                    emptyList(),
                )
                else -> same
            }
            is WatchCallEvent.Failed -> if (live != null) end(live, event.reason, isEmergency) else same
            is WatchCallEvent.Refer -> refer(current, event.outcome, isEmergency) ?: same
            is WatchCallEvent.MovedTo -> when {
                // The PBX's BYE for the moved leg can come before the move's status says so.
                current?.phase == WatchCallPhase.Ended(WatchEndReason.REMOTE_HUNG_UP) ->
                    WatchCallUpdate(current.copy(phase = WatchCallPhase.Ended(WatchEndReason.MOVED)), emptyList())
                live == null || live.phase == WatchCallPhase.Ringing -> same
                else -> end(live, WatchEndReason.MOVED, isEmergency)
            }
        }
    }

    private fun push(current: WatchCall?, live: WatchCall?, push: CallPush, move: MoveDecision): WatchCallUpdate {
        // A repeated push for the call already here: nothing to do.
        if (current?.callToken == push.callToken) return WatchCallUpdate(current, emptyList())
        // A move this watch asked for that already failed or timed out: refused, never rung or missed.
        if (move == MoveDecision.Reject) return WatchCallUpdate(current, listOf(WatchCallEffect.RejectBusy(push.callToken)))
        val remote = push.originate?.to ?: CallPush.number(push.callerUri)
        val caller = if (push.originate == null) IncomingIdentity(push.callerUri, push.callerName) else null
        val name = caller?.name
        val visibleNumber = push.originate?.to ?: caller?.number
        if (live != null) {
            // One call at a time: the second caller hears busy and the user sees a missed call ("while on
            // another call" unless the call here was only ringing). A move is refused too, but its call goes
            // on where it was: not a missed call.
            val busy = WatchCallEffect.RejectBusy(push.callToken)
            return WatchCallUpdate(
                current,
                if (push.moveId != null) {
                    listOf(busy)
                } else {
                    listOf(busy, WatchCallEffect.PostMissed(
                        remote, name, returning = push.returning && push.originate == null,
                        onAnotherCall = live.phase != WatchCallPhase.Ringing, visibleNumber = visibleNumber,
                    ))
                },
            )
        }
        val call = WatchCall(
            key = "in:${push.callToken}",
            callId = "incoming-${push.callToken}",
            callToken = push.callToken,
            remote = remote,
            remoteName = name,
            visibleNumber = visibleNumber,
            direction = WatchCallDirection.INCOMING,
            phase = WatchCallPhase.Ringing,
            originate = push.originate,
            returning = push.returning && push.originate == null && push.moveId == null,
        )
        return when (move) {
            // The watch's own move: answered with no ring (the manager accepts it once the engine knows it).
            is MoveDecision.AutoAnswer -> {
                val moved = call.copy(movingFrom = push.moveFrom.orEmpty(), movedHere = true, originalStartMillis = move.callStartedAtMillis)
                WatchCallUpdate(moved, listOf(WatchCallEffect.AcceptMove(moved)))
            }
            MoveDecision.RingMoving -> {
                val moving = call.copy(movingFrom = push.moveFrom.orEmpty())
                WatchCallUpdate(moving, listOf(WatchCallEffect.ShowIncoming(moving)))
            }
            else -> WatchCallUpdate(call, listOf(WatchCallEffect.ShowIncoming(call)))
        }
    }

    /** The offer named a move the push did not: label the ring, or take the watch's own move with no more ringing. */
    private fun moveOffer(live: WatchCall?, event: WatchCallEvent.MoveOffer): WatchCallUpdate? {
        if (live == null || live.callToken != event.callToken || live.phase != WatchCallPhase.Ringing) return null
        if (live.movingFrom != null || live.movedHere) return null
        val from = event.movingFrom.orEmpty()
        return when (val move = event.move) {
            is MoveDecision.AutoAnswer -> {
                val moved = live.copy(movingFrom = from, movedHere = true, originalStartMillis = move.callStartedAtMillis, returning = false)
                WatchCallUpdate(moved, listOf(WatchCallEffect.StopRinging, WatchCallEffect.AcceptMove(moved)))
            }
            MoveDecision.RingMoving -> WatchCallUpdate(live.copy(movingFrom = from, returning = false), emptyList())
            MoveDecision.Reject -> end(live, WatchEndReason.ANSWERED_ELSEWHERE) { false }.let {
                it.copy(effects = it.effects.filterNot { e -> e is WatchCallEffect.PostMissed } + WatchCallEffect.RejectBusy(event.callToken))
            }
            MoveDecision.Ring -> null
        }
    }

    private fun dial(
        current: WatchCall?,
        live: WatchCall?,
        event: WatchCallEvent.Dial,
        isEmergency: (String) -> Boolean,
    ): WatchCallUpdate {
        // Emergency numbers never go over VoIP: they only reach a dialer, from the emergency screen.
        if (isEmergency(event.destination)) return WatchCallUpdate(current, emptyList())
        // A live call blocks a new one, except the originate leg, which the call it asked for replaces.
        if (live != null && live.originate == null) return WatchCallUpdate(current, emptyList())
        val call = WatchCall(
            key = "out:${event.callId}",
            callId = event.callId,
            callToken = null,
            remote = event.destination,
            remoteName = null,
            direction = WatchCallDirection.OUTGOING,
            phase = WatchCallPhase.Dialing,
        )
        return WatchCallUpdate(call, listOf(WatchCallEffect.StartForeground))
    }

    private fun engine(
        live: WatchCall?,
        event: WatchCallEvent.Engine,
        nowElapsed: Long,
        isEmergency: (String) -> Boolean,
    ): WatchCallUpdate? {
        if (live == null || live.callId != event.callId) return null
        return when (event.state) {
            CallState.CONNECTED -> {
                val effects = mutableListOf<WatchCallEffect>()
                if (live.phase == WatchCallPhase.Ringing) effects += WatchCallEffect.StopRinging
                if (live.originate == null) effects += WatchCallEffect.StartForeground
                if (live.returning && live.connectedAtElapsed == null) effects += WatchCallEffect.ReleaseMissed(live.remote)
                WatchCallUpdate(
                    live.copy(phase = WatchCallPhase.Active, connectedAtElapsed = live.connectedAtElapsed ?: nowElapsed),
                    effects,
                )
            }
            CallState.ON_HOLD ->
                if (live.connectedAtElapsed != null) WatchCallUpdate(live.copy(phase = WatchCallPhase.Held), emptyList()) else null
            CallState.ENDED -> {
                // Canceled because another device or person answered: never a missed call.
                val reason = if (event.cancelReason == CancelReason.ANSWERED_ELSEWHERE && live.connectedAtElapsed == null) {
                    WatchEndReason.ANSWERED_ELSEWHERE
                } else {
                    endReason(event.endReason, live.direction)
                }
                val ended = end(live, reason, isEmergency)
                if (live.returning && reason == WatchEndReason.ANSWERED_ELSEWHERE) {
                    ended.copy(effects = ended.effects + WatchCallEffect.ReleaseMissed(live.remote))
                } else {
                    ended
                }
            }
            // The watch stays on its outgoing screen until the far end answers.
            // Provisional audio must not start the connected timer.
            CallState.DIALING, CallState.RINGING, CallState.EARLY_MEDIA,
            CallState.IDLE, CallState.INCOMING, CallState.CONNECTING -> null
        }
    }

    /** The engine's reason, as the watch tells it. */
    fun endReason(reason: EndReason?, direction: WatchCallDirection): WatchEndReason = when (reason) {
        EndReason.LOCAL_HANGUP, EndReason.CANCELLED, EndReason.HELD_FOR_YOU -> WatchEndReason.HUNG_UP
        EndReason.REMOTE_HANGUP, null -> WatchEndReason.REMOTE_HUNG_UP
        EndReason.CALLER_CANCELLED -> WatchEndReason.CALLER_CANCELED
        EndReason.ANSWERED_ELSEWHERE -> WatchEndReason.ANSWERED_ELSEWHERE
        EndReason.REJECTED ->
            if (direction == WatchCallDirection.OUTGOING) WatchEndReason.BUSY else WatchEndReason.DECLINED
        EndReason.TRANSFERRED, EndReason.MOVED -> WatchEndReason.MOVED
        EndReason.FAILED -> WatchEndReason.FAILED
        EndReason.NO_MEDIA -> WatchEndReason.STAYED_ELSEWHERE
    }

    private fun refer(current: WatchCall?, outcome: ReferOutcome, isEmergency: (String) -> Boolean): WatchCallUpdate? {
        val call = current ?: return null
        val marker = call.originate ?: return null
        return when (outcome) {
            is ReferOutcome.Dial -> {
                if (isEmergency(outcome.to)) {
                    endAfterRefer(call, WatchEndReason.FAILED, offer = false, isEmergency)
                } else {
                    WatchCallUpdate(call, listOf(WatchCallEffect.DialOut(outcome.to)))
                }
            }
            ReferOutcome.Refused -> endAfterRefer(call, WatchEndReason.FAILED, offer = false, isEmergency)
            ReferOutcome.NotPlaced, ReferOutcome.Mismatch ->
                endAfterRefer(call, WatchEndReason.FAILED, offer = !isEmergency(marker.to), isEmergency)
            // Already dialed once: nothing more to do or say.
            ReferOutcome.AlreadyHandled ->
                if (call.isLive) WatchCallUpdate(call.copy(phase = WatchCallPhase.Ended(WatchEndReason.HUNG_UP)), listOf(WatchCallEffect.StopForeground)) else null
        }
    }

    /** The originate leg's wait is over without a call: it may already have ended when the PBX hung up its leg. */
    private fun endAfterRefer(
        call: WatchCall,
        reason: WatchEndReason,
        offer: Boolean,
        isEmergency: (String) -> Boolean,
    ): WatchCallUpdate {
        if (call.isLive) {
            val ended = end(call, reason, isEmergency)
            return if (offer) ended else ended.copy(effects = ended.effects.filterNot { it is WatchCallEffect.OfferOtherMode })
        }
        val effects = if (offer) listOf(WatchCallEffect.OfferOtherMode(call.originate!!.to, reason)) else emptyList()
        return WatchCallUpdate(call.copy(phase = WatchCallPhase.Ended(reason)), effects)
    }

    private fun end(call: WatchCall, reason: WatchEndReason, isEmergency: (String) -> Boolean): WatchCallUpdate {
        val ended = call.copy(phase = WatchCallPhase.Ended(reason))
        val effects = mutableListOf<WatchCallEffect>()
        val destination = call.originate?.to ?: call.remote
        val offer = call.visibleNumber != null && destination.isNotBlank() && !isEmergency(destination)
        if (call.phase == WatchCallPhase.Ringing) {
            effects += WatchCallEffect.StopRinging
            // Only the user's Answer asks for the microphone: a refusal is the watch failing them, not a missed call.
            if (reason == WatchEndReason.NO_MICROPHONE && offer) effects += WatchCallEffect.OfferOtherMode(destination, reason)
            // The originate ring is the user's own call starting, never a missed call; nor is a move,
            // whose call was already answered on another device.
            val moving = call.movingFrom != null || call.movedHere
            if (reason in MISSED && call.originate == null && !moving) {
                effects += WatchCallEffect.PostMissed(
                    call.remote, call.remoteName, call.returning, visibleNumber = call.visibleNumber,
                )
            }
            return WatchCallUpdate(ended, effects)
        }
        effects += WatchCallEffect.StopForeground
        if (reason in FAILURES && offer) {
            effects += WatchCallEffect.OfferOtherMode(destination, reason)
        }
        return WatchCallUpdate(ended, effects)
    }
}
