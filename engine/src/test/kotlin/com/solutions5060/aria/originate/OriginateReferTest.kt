package com.solutions5060.aria.originate

import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.ui.components.PhoneFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import uniffi.aria_mobile.MobileException
import uniffi.aria_mobile.OriginateMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginateReferTest {

    private val marker = OriginatePush("5b1f0c1e-0000-4000-8000-000000000001", "+15550100")

    // --- the watcher: the core owns the status request, auth and routing ---

    private val marker2 = OriginatePush(marker.id, "+15550199")

    private fun TestScope.watcher(
        handled: HandledOriginateIds = InMemoryHandledOriginateIds(),
        pauses: MutableList<Long> = mutableListOf(),
        isEmergency: (String) -> Boolean = { false },
        // The test scheduler's own dispatcher, so virtual time is not outrun by a real thread.
        io: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler),
        fetch: suspend () -> OriginatePush?,
    ) = OriginateReferWatcher(
        io = io,
        fetch = fetch,
        handled = handled,
        pause = { pauses += it; delay(it) },
        isEmergency = isEmergency,
    )

    @Test
    fun dialsTheTargetOnceTheReferAppears() = runTest {
        val replies = mutableListOf<OriginatePush?>(null, null, marker)
        val pauses = mutableListOf<Long>()
        val out = watcher(pauses = pauses) { replies.removeAt(0) }.await(marker)
        assertEquals(ReferOutcome.Dial("+15550100"), out)
        assertEquals(listOf(500L, 500L), pauses)
    }

    @Test
    fun neverDialsWithoutAReferAndGivesUpAtAnElapsedFifteenSecondDeadline() = runTest {
        val out = watcher { null }.await(marker)
        assertEquals(ReferOutcome.NotPlaced, out)
        assertEquals(15_000L, currentTime)
    }

    @Test
    fun theDeadlineIsElapsedTimeNotAPollCount() = runTest {
        // Each poll takes 4 s: a count of 30 polls would wait two minutes; the deadline is still 15 s.
        var polls = 0
        val out = watcher { polls++; delay(4_000); null }.await(marker)
        assertEquals(ReferOutcome.NotPlaced, out)
        assertEquals(15_000L, currentTime)
        assertTrue(polls < 5)
    }

    @Test
    fun aReferThatComesAfterTheDeadlineIsNotDialed() = runTest {
        val out = watcher { delay(16_000); marker }.await(marker)
        assertEquals(ReferOutcome.NotPlaced, out)
    }

    @Test
    fun aCallThatEndedWithoutAReferStopsTheWaitAtOnce() = runTest {
        var polls = 0
        val out = watcher { polls++; throw MobileException.CallFailed("ended") }.await(marker)
        assertEquals(ReferOutcome.NotPlaced, out)
        assertEquals(1, polls)
    }

    @Test
    fun aReferTheCoreRejectsAsInvalidStateIsNeverDialed() = runTest {
        var polls = 0
        val out = watcher { polls++; throw MobileException.InvalidState("differs") }.await(marker)
        assertEquals(ReferOutcome.Mismatch, out)
        assertEquals(1, polls)
    }

    @Test
    fun transientFailuresKeepPollingUntilTheDeadline() = runTest {
        val replies = mutableListOf<Any?>(
            MobileException.NetworkException("x"),
            MobileException.AuthenticationException("x"),
            MobileException.Timeout("x"),
            marker,
        )
        val out = watcher { replies.removeAt(0).let { if (it is Exception) throw it else it as OriginatePush? } }.await(marker)
        assertEquals(ReferOutcome.Dial("+15550100"), out)
    }

    @Test
    fun failuresForeverEndAsNotPlacedAtTheDeadline() = runTest {
        val out = watcher { throw MobileException.NetworkException("down") }.await(marker)
        assertEquals(ReferOutcome.NotPlaced, out)
        assertEquals(15_000L, currentTime)
    }

    @Test
    fun aReferForAnotherIdOrNumberIsRefused() = runTest {
        assertEquals(ReferOutcome.Mismatch, watcher { OriginatePush("other", "+15550100") }.await(marker))
        assertEquals(ReferOutcome.Mismatch, watcher { marker2 }.await(marker))
    }

    @Test
    fun dialsAtMostOncePerId() = runTest {
        val handled = InMemoryHandledOriginateIds()
        assertEquals(ReferOutcome.Dial("+15550100"), watcher(handled) { marker }.await(marker))
        assertEquals(ReferOutcome.AlreadyHandled, watcher(handled) { marker }.await(marker))
    }

    @Test
    fun aMismatchDoesNotUseUpTheId() = runTest {
        val handled = InMemoryHandledOriginateIds()
        watcher(handled) { marker2 }.await(marker)
        assertEquals(ReferOutcome.Dial("+15550100"), watcher(handled) { marker }.await(marker))
    }

    @Test
    fun anEmergencyTargetIsNeverDialed() = runTest {
        val m = OriginatePush(marker.id, "911")
        assertEquals(ReferOutcome.Refused, watcher(isEmergency = { it == "911" }) { m }.await(m))
    }

    // --- the id is persisted off the calling thread, before dialing ---

    @Test
    fun theIdIsRecordedOffTheCallingThreadBeforeTheDialIsReported() = kotlinx.coroutines.runBlocking {
        val callerThread = Thread.currentThread()
        var markedOn: Thread? = null
        val handled = object : HandledOriginateIds {
            override fun markIfNew(id: String): Boolean {
                markedOn = Thread.currentThread()
                return true
            }
        }
        val out = OriginateReferWatcher(fetch = { marker }, handled = handled, pause = { delay(it) }).await(marker)
        assertEquals(ReferOutcome.Dial("+15550100"), out)
        assertTrue("persisted on the calling thread", markedOn != null && markedOn !== callerThread)
    }

    // --- an Answer before the offer's marker is cached waits for it, within the deadline ---

    @Test
    fun anAnswerBeforeTheOfferMarkerArrivesWaitsForItThenDials() = runTest {
        val offers = mutableListOf<OriginatePush?>(null, null, marker)
        val out = watcher { marker }.await(marker) { offers.removeAt(0) }
        assertEquals(ReferOutcome.Dial("+15550100"), out)
        assertEquals(1_000L, currentTime)
    }

    @Test
    fun anOfferMarkerThatNeverArrivesEndsAtTheSameDeadlineWithNothingDialed() = runTest {
        val out = watcher { marker }.await(marker) { null }
        assertEquals(ReferOutcome.NotPlaced, out)
        assertEquals(15_000L, currentTime)
    }

    @Test
    fun anOfferMarkerThatArrivesLateAndDisagreesIsStillRefused() = runTest {
        val offers = mutableListOf<OriginatePush?>(null, marker2)
        assertEquals(ReferOutcome.Mismatch, watcher { marker }.await(marker) { offers.removeAt(0) })
    }

    // --- an originate leg has no audio ---

    @Test
    fun theOriginateLegOpensNoAudioNoMicrophoneServiceAndNoPostCallWork() {
        assertFalse(OriginateCall.usesAudio(originated = true))
        assertFalse(OriginateCall.runsPostCallWork(originated = true))
        assertTrue(OriginateCall.usesAudio(originated = false))
        assertTrue(OriginateCall.runsPostCallWork(originated = false))
    }

    // --- the ring's marker must equal the offer's ---

    @Test
    fun watchesOnlyWhenThePushAndTheOfferCarryTheSameMarker() {
        assertEquals(marker, OriginateCall.agreedMarker(push = marker, offer = marker.copy()))
        assertNull(OriginateCall.agreedMarker(push = marker, offer = marker2))
        assertNull(OriginateCall.agreedMarker(push = marker, offer = OriginatePush("other", marker.to)))
        assertNull(OriginateCall.agreedMarker(push = marker, offer = null))
        assertNull(OriginateCall.agreedMarker(push = null, offer = marker))
    }

    @Test
    fun theOffersMarkerIsReadThroughTheSameCharacterRules() {
        assertEquals(marker, OriginatePush.fromOffer(OriginateMarker(marker.id, marker.to)))
        assertNull(OriginatePush.fromOffer(OriginateMarker(marker.id, "sip:x@y")))
        assertNull(OriginatePush.fromOffer(null))
    }

    @Test
    fun theWaitStartsAfterAnAnswerEvenIfTheLegEndedDuringIt() {
        // The PBX hangs up right after its REFER, so an Ended during the accept is normal.
        assertTrue(OriginateCall.watchAfterAnswer(hasMarker = true, localHangupRequested = false))
        assertFalse(OriginateCall.watchAfterAnswer(hasMarker = true, localHangupRequested = true))
        assertFalse(OriginateCall.watchAfterAnswer(hasMarker = false, localHangupRequested = false))
    }

    @Test
    fun theRingShowsTheNumberAsPeopleReadIt() {
        assertEquals(PhoneFormat.display("+15550100"), OriginateCall.shownNumber("+15550100"))
        assertEquals("5551", OriginateCall.shownNumber("5551"))
    }

    @Test
    fun handledIdsAreCappedButKeepTheNewest() {
        val h = InMemoryHandledOriginateIds(limit = 2)
        assertTrue(h.markIfNew("a")); assertTrue(h.markIfNew("b")); assertTrue(h.markIfNew("c"))
        assertFalse(h.markIfNew("c"))
        assertTrue(h.markIfNew("a"))
    }

    @Test
    fun handledIdsSurviveARestartThroughPersist() {
        var saved = emptyList<String>()
        val first = InMemoryHandledOriginateIds(persist = { saved = it })
        assertTrue(first.markIfNew("x"))
        val second = InMemoryHandledOriginateIds(initial = saved)
        assertFalse(second.markIfNew("x"))
    }

    // --- requesting side hint ---

    private fun device(label: String, ua: String? = null) = MoveDevice("r", label, ua, null, true, canPlaceCalls = true)

    @Test
    fun aPhoneIsToldToAnswerOnItWhileItRings() {
        val phone = device("Josh's iPhone")
        assertTrue(OriginateHint.answerOnPhone(phone, null))
        assertTrue(OriginateHint.answerOnPhone(phone, OriginateStatus.PENDING))
        assertTrue(OriginateHint.answerOnPhone(phone, OriginateStatus.RINGING))
        assertFalse(OriginateHint.answerOnPhone(phone, OriginateStatus.CONNECTED))
        assertTrue(OriginateHint.answerOnPhone(device("Pixel", "Aria Android/0.9"), OriginateStatus.RINGING))
        assertFalse(OriginateHint.answerOnPhone(device("Desk phone"), OriginateStatus.RINGING))
        assertFalse(OriginateHint.answerOnPhone(device("Aria on Mac"), OriginateStatus.RINGING))
    }

    @Test
    fun theOriginateLegIsNeverRecordedInHistory() {
        assertFalse(OriginateCall.recordsHistory(originated = true))
        assertTrue(OriginateCall.recordsHistory(originated = false))
    }
}
