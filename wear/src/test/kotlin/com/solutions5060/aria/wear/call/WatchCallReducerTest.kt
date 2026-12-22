package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.CallMovePolicy
import com.solutions5060.aria.move.MoveDecision
import com.solutions5060.aria.move.PendingMove
import com.solutions5060.aria.originate.OriginatePush
import com.solutions5060.aria.originate.ReferOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallState
import uniffi.aria_mobile.CancelReason
import uniffi.aria_mobile.EndReason

class WatchCallReducerTest {
    private val notEmergency: (String) -> Boolean = { false }

    private fun reduce(
        current: WatchCall?,
        event: WatchCallEvent,
        now: Long = 1_000L,
        isEmergency: (String) -> Boolean = notEmergency,
    ) = WatchCallReducer.reduce(current, event, now, isEmergency)

    private fun push(token: String = "token1", originate: OriginatePush? = null) =
        CallPush(token, "sip:+13035550100@pbx.example.com", "Alex", "https://push.example.com", originate)

    @Test fun aUriOrDomainInTheNameDoesNotReachTheRingOrMissedCall() {
        val uri = "sip:1002@pbx.example.com:5061;transport=tls"
        for (name in listOf(uri, "1002@pbx.example.com", "pbx.example.com", "PBX.example.com:5061", "1002")) {
            val payload = push().copy(callerUri = uri, callerName = name, returning = true)
            val call = reduce(null, WatchCallEvent.Push(payload)).call!!
            assertTrue(call.returning)
            assertEquals("1002", call.remote)
            assertEquals("1002", call.visibleNumber)
            assertNull(call.remoteName)
            assertEquals(uri, payload.callerUri)
            val missed = reduce(call, WatchCallEvent.Failed(WatchEndReason.NO_NETWORK)).effects
                .filterIsInstance<WatchCallEffect.PostMissed>().single()
            assertTrue(missed.returning)
            assertEquals("1002", missed.visibleNumber)
            assertNull(missed.remoteName)
        }
    }

    @Test fun keepTheNameAndDisplayNumberWithoutChangingTheCallAddress() {
        val uri = "SIPS:1002@pbx.example.com;transport=tls?subject=Test"
        val payload = push().copy(callerUri = uri, callerName = "\"Alex\" <$uri>")
        val call = reduce(null, WatchCallEvent.Push(payload)).call!!
        assertEquals("Alex", call.remoteName)
        assertEquals("1002", call.visibleNumber)
        assertEquals(CallPush.number(uri), call.remote)
        assertEquals(uri, payload.callerUri)
    }

    @Test fun privateCallCanBeAnsweredButNeverShowsTheNumberOrOffersToDialIt() {
        val privateCall = push("hidden").copy(callerUri = "sip:101@pbx.example.com", callerName = "Withheld")
        val ring = reduce(null, WatchCallEvent.Push(privateCall)).call!!
        assertEquals("101", ring.remote)
        assertNull(ring.remoteName)
        assertNull(ring.visibleNumber)
        assertTrue(reduce(ring, WatchCallEvent.Answer).call!!.isLive)
        val fail = reduce(ring, WatchCallEvent.Failed(WatchEndReason.NO_MICROPHONE))
        assertFalse(fail.effects.any { it is WatchCallEffect.OfferOtherMode })
        val busy = reduce(active(), WatchCallEvent.Push(privateCall))
        val missed = busy.effects.filterIsInstance<WatchCallEffect.PostMissed>().single()
        assertTrue(missed.onAnotherCall)
        assertEquals("101", missed.remote)
        assertNull(missed.visibleNumber)
        assertNull(missed.remoteName)
    }

    private fun ringing(token: String = "token1", originate: OriginatePush? = null): WatchCall =
        reduce(null, WatchCallEvent.Push(push(token, originate))).call!!

    private fun dialing(destination: String = "102", isEmergency: (String) -> Boolean = notEmergency): WatchCall =
        reduce(null, WatchCallEvent.Dial(destination, "out-1"), isEmergency = isEmergency).call!!

    private fun active(): WatchCall {
        val connecting = reduce(ringing(), WatchCallEvent.Answer).call!!
        return reduce(connecting, WatchCallEvent.Engine(connecting.callId!!, CallState.CONNECTED, null)).call!!
    }

    @Test
    fun outgoingProgressKeepsTheWatchDialingUntilAnAnswer() {
        val outgoing = dialing()
        val id = outgoing.callId!!
        val states = listOf(CallState.DIALING, CallState.RINGING, CallState.EARLY_MEDIA)
        for (state in states) {
            val update = reduce(outgoing, WatchCallEvent.Engine(id, state, null))
            assertEquals(outgoing, update.call)
            assertTrue(update.effects.isEmpty())
            assertNull(update.call!!.connectedAtElapsed)
        }
        val answered = reduce(outgoing, WatchCallEvent.Engine(id, CallState.CONNECTED, null), now = 4_000L).call!!
        assertEquals(WatchCallPhase.Active, answered.phase)
        assertEquals(4_000L, answered.connectedAtElapsed)
        // A late provisional event cannot turn a connected call back into a dialing call.
        assertEquals(answered, reduce(answered, WatchCallEvent.Engine(id, CallState.EARLY_MEDIA, null)).call)
    }

    @Test
    fun aCallComingBackRingsAsTheFarPartyMarkedReturning() {
        val update = reduce(null, WatchCallEvent.Push(push().copy(returning = true)))
        val call = update.call!!
        assertTrue(call.returning)
        assertEquals("Alex", call.remoteName)
        assertEquals("+13035550100", call.remote)
        assertEquals(WatchCallDirection.INCOMING, call.direction)
        assertEquals(listOf<WatchCallEffect>(WatchCallEffect.ShowIncoming(call)), update.effects)
        assertFalse(ringing().returning)
    }

    @Test
    fun aMoveTheOfferRevealsTakesTheLineFromReturning() {
        val ringing = reduce(null, WatchCallEvent.Push(push().copy(returning = true))).call!!
        val moving = reduce(ringing, WatchCallEvent.MoveOffer("token1", MoveDecision.RingMoving, "Desk")).call!!
        assertFalse(moving.returning)
        assertEquals("Desk", moving.movingFrom)
    }

    @Test
    fun aMoveOrOriginateRingIsNeverMarkedReturning() {
        val moving = reduce(null, WatchCallEvent.Push(push().copy(returning = true, moveId = "m-1"), MoveDecision.RingMoving)).call!!
        assertFalse(moving.returning)
        val originate = reduce(null, WatchCallEvent.Push(push(originate = OriginatePush("o-1", "+13035550100")).copy(returning = true))).call!!
        assertFalse(originate.returning)
    }

    @Test
    fun pushRingsAndShowsIncoming() {
        val update = reduce(null, WatchCallEvent.Push(push()))
        val call = update.call!!
        assertEquals(WatchCallPhase.Ringing, call.phase)
        assertEquals(WatchCallDirection.INCOMING, call.direction)
        assertEquals("token1", call.callToken)
        assertEquals("Alex", call.remoteName)
        assertEquals(listOf<WatchCallEffect>(WatchCallEffect.ShowIncoming(call)), update.effects)
    }

    @Test
    fun secondPushWhileInCallIsBusy() {
        val current = active()
        val update = reduce(current, WatchCallEvent.Push(push("token2")))
        assertEquals(current, update.call)
        assertEquals(
            listOf(WatchCallEffect.RejectBusy("token2"), WatchCallEffect.PostMissed("+13035550100", "Alex", onAnotherCall = true)),
            update.effects,
        )
    }

    @Test
    fun aSecondPushWhileOneRingsIsAPlainMissedCall() {
        // The user was on no call: only another ring was up.
        val current = ringing()
        val update = reduce(current, WatchCallEvent.Push(push("token2")))
        assertEquals(current, update.call)
        assertEquals(
            listOf(WatchCallEffect.RejectBusy("token2"), WatchCallEffect.PostMissed("+13035550100", "Alex", onAnotherCall = false)),
            update.effects,
        )
    }

    @Test
    fun aSecondPushWhilePlacingACallIsMissedWhileOnAnotherCall() {
        val update = reduce(dialing(), WatchCallEvent.Push(push("token2")))
        assertTrue(update.effects.filterIsInstance<WatchCallEffect.PostMissed>().single().onAnotherCall)
    }

    @Test
    fun duplicatePushIsDropped() {
        val first = ringing()
        val update = reduce(first, WatchCallEvent.Push(push()))
        assertEquals(first, update.call)
        assertTrue(update.effects.isEmpty())
    }

    @Test
    fun answerConnects() {
        val answered = reduce(ringing(), WatchCallEvent.Answer)
        val connecting = answered.call!!
        assertEquals(WatchCallPhase.Connecting, connecting.phase)
        assertTrue(WatchCallEffect.StopRinging in answered.effects)
        val connected = reduce(connecting, WatchCallEvent.Engine(connecting.callId!!, CallState.CONNECTED, null), now = 5_000L)
        val call = connected.call!!
        assertEquals(WatchCallPhase.Active, call.phase)
        assertEquals(5_000L, call.connectedAtElapsed)
        assertTrue(WatchCallEffect.StartForeground in connected.effects)
    }

    @Test
    fun answeredElsewhereEndsQuietly() {
        val call = ringing()
        val update = reduce(call, WatchCallEvent.Engine(call.callId!!, CallState.ENDED, EndReason.ANSWERED_ELSEWHERE))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.ANSWERED_ELSEWHERE), update.call!!.phase)
        assertTrue(WatchCallEffect.StopRinging in update.effects)
        assertFalse(update.effects.any { it is WatchCallEffect.PostMissed })
        assertFalse(update.effects.any { it is WatchCallEffect.OfferOtherMode })
    }

    @Test
    fun pushAfterCallerCanceledEndsQuietly() {
        val call = ringing()
        val update = reduce(call, WatchCallEvent.Engine(call.callId!!, CallState.ENDED, EndReason.CALLER_CANCELLED))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.CALLER_CANCELED), update.call!!.phase)
        assertEquals(1, update.effects.count { it is WatchCallEffect.PostMissed })
        assertFalse(update.effects.any { it is WatchCallEffect.OfferOtherMode })
        // A late repeat of the same end changes nothing.
        assertTrue(reduce(update.call, WatchCallEvent.Engine(call.callId, CallState.ENDED, EndReason.CALLER_CANCELLED)).effects.isEmpty())
    }

    @Test
    fun declineEnds() {
        val update = reduce(ringing(), WatchCallEvent.Decline)
        assertEquals(WatchCallPhase.Ended(WatchEndReason.DECLINED), update.call!!.phase)
        assertTrue(WatchCallEffect.StopRinging in update.effects)
        assertFalse(update.effects.any { it is WatchCallEffect.PostMissed })
    }

    @Test
    fun failureOffersOtherMode() {
        val update = reduce(dialing("102"), WatchCallEvent.Failed(WatchEndReason.NO_NETWORK))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.NO_NETWORK), update.call!!.phase)
        assertTrue(WatchCallEffect.OfferOtherMode("102", WatchEndReason.NO_NETWORK) in update.effects)
        assertTrue(WatchCallEffect.StopForeground in update.effects)
    }

    @Test
    fun microphoneDeniedOffersOtherMode() {
        val update = reduce(dialing("102"), WatchCallEvent.Failed(WatchEndReason.NO_MICROPHONE))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.NO_MICROPHONE), update.call!!.phase)
        assertTrue(WatchCallEffect.OfferOtherMode("102", WatchEndReason.NO_MICROPHONE) in update.effects)
    }

    @Test
    fun microphoneDeniedOnAnswerOffersOtherMode() {
        val update = reduce(ringing(), WatchCallEvent.Failed(WatchEndReason.NO_MICROPHONE))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.NO_MICROPHONE), update.call!!.phase)
        assertTrue(WatchCallEffect.StopRinging in update.effects)
        assertTrue(WatchCallEffect.OfferOtherMode("+13035550100", WatchEndReason.NO_MICROPHONE) in update.effects)
        assertFalse(update.effects.any { it is WatchCallEffect.PostMissed })
    }

    @Test
    fun emergencyNeverOffersOtherMode() {
        val isEmergency: (String) -> Boolean = { it == "911" }
        // The reducer never starts a call to an emergency number...
        val refused = reduce(null, WatchCallEvent.Dial("911", "out-1"), isEmergency = isEmergency)
        assertNull(refused.call)
        assertTrue(refused.effects.isEmpty())
        // ...and even a call already under way to one is never offered to another device.
        val call = dialing("911")
        val update = reduce(call, WatchCallEvent.Failed(WatchEndReason.NO_NETWORK), isEmergency = isEmergency)
        assertFalse(update.effects.any { it is WatchCallEffect.OfferOtherMode })
    }

    @Test
    fun originateReferDialsOnce() {
        val marker = OriginatePush("o-1", "+13035550100")
        val connecting = reduce(ringing(originate = marker), WatchCallEvent.Answer).call!!
        // The originate leg carries no audio: no microphone service for it.
        val connected = reduce(connecting, WatchCallEvent.Engine(connecting.callId!!, CallState.CONNECTED, null))
        assertFalse(WatchCallEffect.StartForeground in connected.effects)
        val update = reduce(connected.call, WatchCallEvent.Refer(ReferOutcome.Dial("+13035550100")))
        assertEquals(listOf<WatchCallEffect>(WatchCallEffect.DialOut("+13035550100")), update.effects)
        // The outgoing call replaces the originate leg.
        val dialed = reduce(update.call, WatchCallEvent.Dial("+13035550100", "out-2"))
        assertEquals(WatchCallDirection.OUTGOING, dialed.call!!.direction)
        assertEquals("out-2", dialed.call?.callId)
        // A second REFER for the replaced leg dials nothing.
        assertTrue(reduce(dialed.call, WatchCallEvent.Refer(ReferOutcome.Dial("+13035550100"))).effects.isEmpty())
    }

    @Test
    fun originateReferToEmergencyIsRefused() {
        val marker = OriginatePush("o-1", "911")
        val connecting = reduce(ringing(originate = marker), WatchCallEvent.Answer).call!!
        val refused = reduce(connecting, WatchCallEvent.Refer(ReferOutcome.Refused), isEmergency = { it == "911" })
        assertEquals(WatchCallPhase.Ended(WatchEndReason.FAILED), refused.call!!.phase)
        assertFalse(refused.effects.any { it is WatchCallEffect.DialOut })
        assertFalse(refused.effects.any { it is WatchCallEffect.OfferOtherMode })
        // A REFER naming an emergency number is refused here too, whatever the watcher said.
        val dial = reduce(connecting, WatchCallEvent.Refer(ReferOutcome.Dial("911")), isEmergency = { it == "911" })
        assertFalse(dial.effects.any { it is WatchCallEffect.DialOut })
        assertEquals(WatchCallPhase.Ended(WatchEndReason.FAILED), dial.call!!.phase)
    }

    @Test
    fun theCoresMovedEndReadsAsMoved() {
        val call = active()
        val update = reduce(call, WatchCallEvent.Engine(call.callId!!, CallState.ENDED, EndReason.MOVED))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.MOVED), update.call!!.phase)
    }

    @Test
    fun theCoresNoMediaEndSaysTheCallStayedElsewhere() {
        val call = active()
        val update = reduce(call, WatchCallEvent.Engine(call.callId!!, CallState.ENDED, EndReason.NO_MEDIA))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.STAYED_ELSEWHERE), update.call!!.phase)
    }

    @Test
    fun movedEndsWithMoved() {
        val update = reduce(active(), WatchCallEvent.MovedTo("Pixel 9"))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.MOVED), update.call!!.phase)
        assertTrue(WatchCallEffect.StopForeground in update.effects)
        // The far end's BYE for the moved leg may arrive first: the call still reads as moved, with nothing to redo.
        val call = active()
        val byeFirst = reduce(call, WatchCallEvent.Engine(call.callId!!, CallState.ENDED, EndReason.REMOTE_HANGUP)).call
        val late = reduce(byeFirst, WatchCallEvent.MovedTo("Pixel 9"))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.MOVED), late.call!!.phase)
        assertTrue(late.effects.isEmpty())
        // Move is only for an answered call.
        assertEquals(WatchCallPhase.Ringing, reduce(ringing(), WatchCallEvent.MovedTo("Pixel 9")).call!!.phase)
    }

    @Test
    fun endedStopsForeground() {
        val hungUp = reduce(active(), WatchCallEvent.Hangup)
        assertEquals(WatchCallPhase.Ended(WatchEndReason.HUNG_UP), hungUp.call!!.phase)
        assertTrue(WatchCallEffect.StopForeground in hungUp.effects)
        val call = active()
        val remote = reduce(call, WatchCallEvent.Engine(call.callId!!, CallState.ENDED, EndReason.REMOTE_HANGUP))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.REMOTE_HUNG_UP), remote.call!!.phase)
        assertTrue(WatchCallEffect.StopForeground in remote.effects)
        assertFalse(remote.effects.any { it is WatchCallEffect.OfferOtherMode })
    }

    @Test
    fun engineUnavailableWhileRingingIsMissed() {
        val update = reduce(ringing(), WatchCallEvent.Failed(WatchEndReason.ENGINE_UNAVAILABLE))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.ENGINE_UNAVAILABLE), update.call!!.phase)
        assertTrue(WatchCallEffect.StopRinging in update.effects)
        assertTrue(update.effects.any { it is WatchCallEffect.PostMissed })
    }

    @Test
    fun holdAndMuteFollowTheUser() {
        val call = active()
        val held = reduce(call, WatchCallEvent.Hold(true)).call!!
        assertEquals(WatchCallPhase.Held, held.phase)
        assertEquals(WatchCallPhase.Active, reduce(held, WatchCallEvent.Hold(false)).call!!.phase)
        assertTrue(reduce(call, WatchCallEvent.Muted(true)).call!!.muted)
        // Events for some other call are ignored.
        assertEquals(call, reduce(call, WatchCallEvent.Engine("other", CallState.ENDED, EndReason.REMOTE_HANGUP)).call)
    }

    // ── Moves to the watch ──────────────────────────────────────────

    private fun movePush(moveId: String? = "m-1", from: String? = "Pixel 9 Pro") =
        push().copy(moveId = moveId, moveFrom = from)

    @Test
    fun theWatchsOwnMoveIsAcceptedWithoutRinging() {
        val update = reduce(null, WatchCallEvent.Push(movePush(), MoveDecision.AutoAnswer(5_000L)))
        val call = update.call!!
        assertTrue(call.movedHere)
        assertEquals("Pixel 9 Pro", call.movingFrom)
        assertEquals(5_000L, call.originalStartMillis)
        assertEquals(listOf<WatchCallEffect>(WatchCallEffect.AcceptMove(call)), update.effects)
        assertFalse(update.effects.any { it is WatchCallEffect.ShowIncoming })
        // Accepting it goes straight to connecting, like Answer.
        val connecting = reduce(call, WatchCallEvent.Answer).call!!
        assertEquals(WatchCallPhase.Connecting, connecting.phase)
        assertTrue(connecting.movedHere)
    }

    @Test
    fun anotherDevicesMoveRingsLabeled() {
        val update = reduce(null, WatchCallEvent.Push(movePush(from = "Desk phone"), MoveDecision.RingMoving))
        val call = update.call!!
        assertEquals("Desk phone", call.movingFrom)
        assertFalse(call.movedHere)
        assertEquals(listOf<WatchCallEffect>(WatchCallEffect.ShowIncoming(call)), update.effects)
    }

    @Test
    fun aMoveFromAnUnknownDeviceRingsWithAnEmptyLabel() {
        val call = reduce(null, WatchCallEvent.Push(movePush(from = null), MoveDecision.RingMoving)).call!!
        assertEquals("", call.movingFrom)
    }

    @Test
    fun aFailedOwnMoveIsRefusedNotRungOrMissed() {
        val update = reduce(null, WatchCallEvent.Push(movePush(), MoveDecision.Reject))
        assertNull(update.call)
        assertEquals(listOf<WatchCallEffect>(WatchCallEffect.RejectBusy("token1")), update.effects)
    }

    @Test
    fun anOfferThatNamesTheOwnMoveStopsTheRingAndAccepts() {
        val ringing = ringing()
        val update = reduce(ringing, WatchCallEvent.MoveOffer("token1", MoveDecision.AutoAnswer(null), "Pixel 9 Pro"))
        val call = update.call!!
        assertTrue(call.movedHere)
        assertEquals(listOf(WatchCallEffect.StopRinging, WatchCallEffect.AcceptMove(call)), update.effects)
    }

    @Test
    fun anOfferForAnotherCallChangesNothing() {
        val ringing = ringing()
        val update = reduce(ringing, WatchCallEvent.MoveOffer("other", MoveDecision.AutoAnswer(null), null))
        assertEquals(ringing, update.call)
        assertTrue(update.effects.isEmpty())
    }

    @Test
    fun aMoveThatReachesABusyWatchIsRefusedButNotMissed() {
        val current = active()
        val update = reduce(current, WatchCallEvent.Push(movePush().copy(callToken = "token2"), MoveDecision.RingMoving))
        assertEquals(current, update.call)
        // The call is still up on the device it was moving from: not a missed call.
        assertEquals(listOf<WatchCallEffect>(WatchCallEffect.RejectBusy("token2")), update.effects)
    }

    @Test
    fun aMovingRingThatEndsIsNotAMissedCall() {
        for (reason in listOf(EndReason.CALLER_CANCELLED, EndReason.REMOTE_HANGUP)) {
            val moving = reduce(null, WatchCallEvent.Push(movePush(from = "Desk phone"), MoveDecision.RingMoving)).call!!
            val ended = reduce(moving, WatchCallEvent.Engine(moving.callId!!, CallState.ENDED, reason))
            assertTrue(WatchCallEffect.StopRinging in ended.effects)
            assertFalse(ended.effects.any { it is WatchCallEffect.PostMissed })
        }
    }

    @Test
    fun theWatchsOwnMoveThatFailsBeforeItIsAnsweredIsNotAMissedCall() {
        val moved = reduce(null, WatchCallEvent.Push(movePush(), MoveDecision.AutoAnswer(null))).call!!
        val failed = reduce(moved, WatchCallEvent.Failed(WatchEndReason.ENGINE_UNAVAILABLE))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.ENGINE_UNAVAILABLE), failed.call!!.phase)
        assertFalse(failed.effects.any { it is WatchCallEffect.PostMissed })
    }

    /** The decision itself is the shared policy: only the watch's own, still-live move is auto-answered. */
    @Test
    fun policyOnlyAutoAnswersTheWatchsOwnLiveMove() {
        val pending = PendingMove("m-1", "c1", 5_000L, requestedAtMillis = 100_000L, remoteNumber = "+13035550100")
        assertEquals(MoveDecision.AutoAnswer(5_000L), CallMovePolicy.decide("M-1", pending, 110_000L))
        // Started from a desk phone: not this watch's move.
        assertEquals(MoveDecision.RingMoving, CallMovePolicy.decide("m-9", pending, 110_000L))
        // Asked for 31 s ago: expired.
        assertEquals(MoveDecision.RingMoving, CallMovePolicy.decide("m-1", pending, 131_000L))
        assertEquals(MoveDecision.Reject, CallMovePolicy.decide("m-1", pending, 110_000L, recentlyFailed = true))
        assertEquals(MoveDecision.Ring, CallMovePolicy.decide(null, pending, 110_000L))
    }

    @Test
    fun pendingMoveStoreClaimsAndRemembersFailures() {
        WatchPendingMove.clear()
        WatchPendingMove.set(PendingMove("m-1", "c1", null, 0L))
        WatchPendingMove.claim("other")
        assertEquals("m-1", WatchPendingMove.get()?.moveId)
        WatchPendingMove.markFailed("M-1", nowMillis = 1_000L)
        assertNull(WatchPendingMove.get())
        assertTrue(WatchPendingMove.recentlyFailed("m-1", nowMillis = 2_000L))
        assertFalse(WatchPendingMove.recentlyFailed("m-1", nowMillis = 1_000L + WatchPendingMove.FAILED_KEEP_MS + 1))
        WatchPendingMove.clear()
    }

    @Test
    fun aRingCanceledBecauseItWasAnsweredElsewhereIsNotMissed() {
        val call = ringing()
        val update = reduce(
            call,
            WatchCallEvent.Engine(call.callId!!, CallState.ENDED, EndReason.CALLER_CANCELLED, CancelReason.ANSWERED_ELSEWHERE),
        )
        assertEquals(WatchCallPhase.Ended(WatchEndReason.ANSWERED_ELSEWHERE), update.call!!.phase)
        assertTrue(update.effects.none { it is WatchCallEffect.PostMissed })
    }

    @Test
    fun aRingCanceledWithNoReasonIsStillMissed() {
        val call = ringing()
        val update = reduce(call, WatchCallEvent.Engine(call.callId!!, CallState.ENDED, EndReason.CALLER_CANCELLED, null))
        assertEquals(WatchCallPhase.Ended(WatchEndReason.CALLER_CANCELED), update.call!!.phase)
        assertEquals(listOf(WatchCallEffect.PostMissed("+13035550100", "Alex", false)), update.effects.filterIsInstance<WatchCallEffect.PostMissed>())
    }

    @Test
    fun aMissedRoundOfACallComingBackIsMarkedSoItIsPostedOnce() {
        val call = reduce(null, WatchCallEvent.Push(push().copy(returning = true))).call!!
        val update = reduce(call, WatchCallEvent.Engine(call.callId!!, CallState.ENDED, EndReason.CALLER_CANCELLED, CancelReason.ROUND_ENDED))
        val missed = update.effects.filterIsInstance<WatchCallEffect.PostMissed>().single()
        assertTrue(missed.returning)
    }

    @Test
    fun missedNoticesForACallComingBackArePostedOncePerPartyInTenMinutes() {
        ReturningMissedNotices.clear()
        assertTrue(ReturningMissedNotices.claim("911", nowMillis = 0))
        assertFalse("the next round", ReturningMissedNotices.claim("911", nowMillis = 30_000))
        assertTrue("another party", ReturningMissedNotices.claim("+13035550100", nowMillis = 30_000))
        assertTrue("after the window", ReturningMissedNotices.claim("911", nowMillis = ReturningMissedNotices.WINDOW_MS))
        ReturningMissedNotices.release("911")
        assertTrue("answered, so a new miss", ReturningMissedNotices.claim("911", nowMillis = ReturningMissedNotices.WINDOW_MS + 1))
        ReturningMissedNotices.clear()
    }

    @Test
    fun aCallComingBackThatIsAnsweredReleasesItsMissedNotice() {
        val ringing = reduce(null, WatchCallEvent.Push(push().copy(returning = true))).call!!
        val connected = reduce(ringing, WatchCallEvent.Engine(ringing.callId!!, CallState.CONNECTED, null))
        assertTrue(WatchCallEffect.ReleaseMissed("+13035550100") in connected.effects)
        val elsewhere = reduce(
            ringing,
            WatchCallEvent.Engine(ringing.callId!!, CallState.ENDED, EndReason.ANSWERED_ELSEWHERE, CancelReason.ANSWERED_ELSEWHERE),
        )
        assertTrue(WatchCallEffect.ReleaseMissed("+13035550100") in elsewhere.effects)
        val plain = reduce(ringing(), WatchCallEvent.Engine("incoming-token1", CallState.CONNECTED, null))
        assertTrue(plain.effects.none { it is WatchCallEffect.ReleaseMissed })
    }

    @Test
    fun aCallComingBackTurnedAwayBusyIsMarkedReturning() {
        val busy = reduce(active(), WatchCallEvent.Push(push("token2").copy(returning = true)))
        assertTrue(busy.effects.filterIsInstance<WatchCallEffect.PostMissed>().single().returning)
    }
}
