package com.solutions5060.aria.fixtures

import com.solutions5060.aria.call.CallPhase
import com.solutions5060.aria.call.CallWaiting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FixturesTest {

    private fun set(scene: FixtureScene, playing: Boolean = false) =
        FixtureSet.standard(scene = scene, voicemailPlaying = playing, nowMillis = 1_800_000_000_000L, nowElapsed = 10_000_000L)

    @Test
    fun onboardingIsSignedOutWithNoCall() {
        val s = set(FixtureScene.ONBOARDING)
        assertNull(s.account)
        assertTrue(s.calls.isEmpty())
    }

    @Test
    fun mainIsSignedInWithDataAndNoCall() {
        val s = set(FixtureScene.MAIN)
        assertNotNull(s.account)
        assertTrue(s.calls.isEmpty())
        assertTrue(s.history.any { it.missed })
        assertTrue(s.voicemail.any { !it.read && it.transcription != null })
        assertTrue(s.contacts.size >= 8)
    }

    @Test
    fun incomingShowsTheRingingCall() {
        val fg = CallWaiting.foreground(set(FixtureScene.INCOMING).calls)
        assertEquals(CallPhase.INCOMING, fg?.phase)
    }

    @Test
    fun inCallIsConnectedWithATimer() {
        val calls = set(FixtureScene.IN_CALL).calls
        assertEquals(1, calls.size)
        assertEquals(CallPhase.ACTIVE, calls[0].phase)
        assertEquals(10_000_000L - 754_000L, calls[0].connectedAtElapsed)
    }

    @Test
    fun unencryptedInCallIsTheSameCallWithoutSrtp() {
        val calls = set(FixtureScene.IN_CALL_UNENCRYPTED).calls
        assertEquals(1, calls.size)
        assertEquals(CallPhase.ACTIVE, calls[0].phase)
        assertEquals(false, calls[0].encrypted)
        assertEquals(true, set(FixtureScene.IN_CALL).calls[0].encrypted)
    }

    @Test
    fun twoCallsHasOneActiveInFrontAndOneHeld() {
        val calls = set(FixtureScene.TWO_CALLS).calls
        val fg = CallWaiting.foreground(calls)
        assertEquals(CallPhase.ACTIVE, fg?.phase)
        val others = CallWaiting.others(calls, fg)
        assertEquals(listOf(CallPhase.HELD), others.map { it.phase })
    }

    @Test
    fun callWaitingPutsTheRingingCallInFront() {
        val calls = set(FixtureScene.CALL_WAITING).calls
        assertEquals(CallPhase.INCOMING, CallWaiting.foreground(calls)?.phase)
    }

    @Test
    fun playingSelectsTheFirstVoicemail() {
        val s = set(FixtureScene.MAIN, playing = true)
        assertEquals(s.voicemail.first().id, s.voicemailPlayingId)
        assertNull(set(FixtureScene.MAIN).voicemailPlayingId)
    }

    @Test
    fun scenesHaveDistinctIds() {
        val ids = FixtureScene.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun holdForMeSceneIsAConnectedOutgoingCallWithTheFlagOnUnlessTurnedOff() {
        val s = set(FixtureScene.IN_CALL_HOLD_FOR_ME)
        assertEquals("in-call-hold-for-me", FixtureScene.IN_CALL_HOLD_FOR_ME.id)
        assertEquals(1, s.calls.size)
        assertEquals(CallPhase.ACTIVE, s.calls[0].phase)
        assertEquals(uniffi.aria_mobile.CallDirection.OUTBOUND, s.calls[0].direction)
        assertTrue(s.holdForMe)
        assertEquals(false, FixtureSet.standard(scene = FixtureScene.IN_CALL_HOLD_FOR_ME, holdForMe = false, nowMillis = 1L, nowElapsed = 1L).holdForMe)
        assertEquals(false, set(FixtureScene.IN_CALL).holdForMe)
    }

    @Test
    fun holdWaitingSceneHasNoCallAndTheFlagOn() {
        val s = set(FixtureScene.HOLD_WAITING)
        assertEquals("hold-waiting", FixtureScene.HOLD_WAITING.id)
        assertTrue(s.calls.isEmpty())
        assertTrue(s.holdForMe)
    }

    @Test
    fun holdReturnSceneIsARingingHoldReturnWithAFlagAndATranscript() {
        val s = set(FixtureScene.INCOMING_HOLD_RETURN)
        assertEquals("incoming-hold-return", FixtureScene.INCOMING_HOLD_RETURN.id)
        assertEquals(1, s.calls.size)
        assertEquals(CallPhase.INCOMING, s.calls[0].phase)
        assertEquals("Acme Bank", s.calls[0].holdReturnName)
        assertEquals(com.solutions5060.aria.fixtures.FakeHoldApi.RETURN_WAIT_ID, s.calls[0].holdReturnId)
        assertTrue(s.holdForMe)
        assertEquals(2, FixtureData.holdReturnTranscript.size)
    }

    @Test
    fun messagesThreadSceneOpensTheUnreadConversationOnTheMessagesTab() {
        val s = set(FixtureScene.MESSAGES_THREAD)
        assertEquals("messages-thread", FixtureScene.MESSAGES_THREAD.id)
        assertTrue(s.calls.isEmpty())
        assertEquals("messages", s.startTab)
        val messages = assertNotNullAndGet(s.messages)
        val (did, number) = assertNotNullAndGet(s.openThread)
        assertEquals(messages.inbox.didId, did)
        assertEquals(messages.conversations.first().remoteNumber, number)
        assertTrue(number in messages.unread)
        val thread = messages.thread(number)
        assertTrue(thread.messages.size >= 4)
        assertTrue(thread.messages.any { it.outbound } && thread.messages.any { !it.outbound })
        // Newest first, as the server sends them, and its newest is the conversation's preview.
        assertEquals(thread.messages.sortedByDescending { it.createdAt }, thread.messages)
        assertEquals(messages.conversations.first().lastBody, thread.messages.first().body)
        // Every conversation opens on something.
        messages.conversations.forEach { assertTrue(messages.thread(it.remoteNumber).messages.isNotEmpty()) }
    }

    @Test
    fun everySignedInSceneIsATextingSeatButOnlyTheThreadSceneOpensOne() {
        FixtureScene.entries.forEach { scene ->
            assertNotNull(scene.id, set(scene).messages)
            if (scene != FixtureScene.MESSAGES_THREAD) assertNull(scene.id, set(scene).openThread)
        }
        assertNull(set(FixtureScene.MAIN).startTab)
        assertEquals("history", FixtureSet.standard(FixtureScene.MESSAGES_THREAD, startTab = "history", nowMillis = 1L, nowElapsed = 1L).startTab)
    }

    @Test
    fun moveToSceneIsTheConnectedCallWithTheMoveSheetOpen() {
        val s = set(FixtureScene.MOVE_TO)
        assertEquals("move-to", FixtureScene.MOVE_TO.id)
        assertEquals(set(FixtureScene.IN_CALL).calls, s.calls)
        assertEquals("move", s.openSheet)
        assertEquals(listOf("Desk phone", "Aria on Mac"), s.moveTargets.map { it.label })
        assertNull(set(FixtureScene.IN_CALL).openSheet)
        // An explicit sheet still wins.
        assertEquals("keypad", FixtureSet.standard(FixtureScene.MOVE_TO, sheet = "keypad", nowMillis = 1L, nowElapsed = 1L).openSheet)
    }

    @Test
    fun poorAudioSceneOpensTheStatsSheetOnALossyCall() {
        val s = set(FixtureScene.IN_CALL_POOR_AUDIO)
        assertEquals("in-call-poor-audio", FixtureScene.IN_CALL_POOR_AUDIO.id)
        assertEquals("stats", s.openSheet)
        val call = s.calls.single()
        val poor = FixtureData.callStats(FixtureScene.IN_CALL_POOR_AUDIO, call)
        assertEquals(uniffi.aria_mobile.CallQuality.POOR, poor.quality)
        assertTrue(
            com.solutions5060.aria.ui.call.StatsHint.MIC_GAPS in
                com.solutions5060.aria.ui.call.CallStatsModel.hints(poor, FixtureData.recentMicGaps(FixtureScene.IN_CALL_POOR_AUDIO)),
        )
        // A phone too busy to send on time; the phone itself is cool, with Battery Saver off.
        assertTrue(poor.heavyLoad)
        assertEquals(
            listOf(com.solutions5060.aria.ui.call.StatsHint.HEAVY_LOAD),
            com.solutions5060.aria.ui.call.CallStatsModel.hints(poor, device = FixtureData.deviceConditions)
                .filter { it.id in setOf("heavy_load", "device_hot", "battery_saver") },
        )
        // The other call scenes are healthy, and nothing on a real phone measures the round trip.
        val good = FixtureData.callStats(FixtureScene.IN_CALL, set(FixtureScene.IN_CALL).calls.single())
        assertEquals(uniffi.aria_mobile.CallQuality.GOOD, good.quality)
        assertEquals(emptyList<Any>(), com.solutions5060.aria.ui.call.CallStatsModel.hints(good, FixtureData.recentMicGaps(FixtureScene.IN_CALL), FixtureData.deviceConditions))
        assertNull(good.rttMs)
        val unencrypted = FixtureData.callStats(FixtureScene.IN_CALL_UNENCRYPTED, set(FixtureScene.IN_CALL_UNENCRYPTED).calls.single())
        assertEquals(false, unencrypted.encrypted)
    }

    private fun <T : Any> assertNotNullAndGet(value: T?): T {
        assertNotNull(value)
        return value!!
    }
}
