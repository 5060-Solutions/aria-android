package com.solutions5060.aria.wear.account

import com.solutions5060.aria.watch.WatchPairError
import com.solutions5060.aria.watch.WatchPairResult
import com.solutions5060.aria.watch.WatchPairingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchPairingHandlerTest {

    private var wipes = 0
    private val replies = mutableListOf<WatchPairResult>()
    private val events = mutableListOf<String>()
    private var result: WatchRegistrationResult = WatchRegistrationResult.Registered("d1", "g1")
    private val store = testStore(null)

    private val handler = WatchPairingHandler(
        store = store,
        register = { result },
        wipe = {
            wipes++
            events += "wipe"
            store.wipe()
        },
        reply = { replies += it },
        unregisterGateway = {
            // The credentials are still there for the gateway call.
            events += if (store.account() != null) "unregister" else "unregister-without-account"
        },
    )

    @Test
    fun acceptedPairSavesRegistersAndReplies() {
        handler.onPair(testPayload(generation = 100).toBytes())
        assertEquals(listOf(WatchPairResult(100, "d1", null)), replies)
        assertEquals(100L, store.heldGeneration)
        assertEquals("101", store.account()?.extension)
        assertEquals(0, wipes)
    }

    @Test
    fun lateOrReplayedPairIsRejected() {
        store.lastUnpairedGeneration = 10
        handler.onPair(testPayload(generation = 10).toBytes())
        assertEquals(listOf(WatchPairResult(10, null, WatchPairError.REJECTED)), replies)
        assertNull(store.account())
    }

    @Test
    fun delayedPairCannotReplaceANewerAccount() {
        store.save(testPayload(generation = 101, extension = "202"))
        handler.onPair(testPayload(generation = 100).toBytes())
        assertEquals(listOf(WatchPairResult(100, null, WatchPairError.REJECTED)), replies)
        assertEquals("202", store.account()?.extension)
        assertEquals(101L, store.heldGeneration)
        assertEquals(0, wipes)
    }

    @Test
    fun pairForAnotherAccountWipesFirst() {
        store.save(testPayload(generation = 50, extension = "202"))
        handler.onPair(testPayload(generation = 100).toBytes())
        assertEquals(1, wipes)
        assertEquals("101", store.account()?.extension)
        assertEquals(100L, store.heldGeneration)
    }

    @Test
    fun samePairAgainDoesNotWipe() {
        store.save(testPayload(generation = 50))
        handler.onPair(testPayload(generation = 100).toBytes())
        assertEquals(0, wipes)
    }

    @Test
    fun platformUnsupportedRepliesWithItAndKeepsNothing() {
        result = WatchRegistrationResult.PlatformUnsupported
        handler.onPair(testPayload().toBytes())
        assertEquals(listOf(WatchPairResult(100, null, WatchPairError.PLATFORM_UNSUPPORTED)), replies)
        assertNull(store.account())
        assertEquals(100L, store.lastUnpairedGeneration)
    }

    @Test
    fun needsPairingRepliesSignInFailedAndWipes() {
        result = WatchRegistrationResult.NeedsPairing
        handler.onPair(testPayload().toBytes())
        assertEquals(listOf(WatchPairResult(100, null, WatchPairError.SIGN_IN_FAILED)), replies)
        assertNull(store.account())
        assertEquals(100L, store.lastUnpairedGeneration)
    }

    @Test
    fun legacyServerThatRequiresPushEndsTheAttempt() {
        result = WatchRegistrationResult.NoPushToken
        handler.onPair(testPayload().toBytes())
        assertEquals(listOf(WatchPairResult(100, null, WatchPairError.PUSH_UNAVAILABLE)), replies)
        assertNull(store.account())
        assertEquals(100L, store.lastUnpairedGeneration)
    }

    @Test
    fun failureIsRepliedAsIs() {
        result = WatchRegistrationResult.Failed(WatchPairError.NETWORK)
        handler.onPair(testPayload().toBytes())
        assertEquals(listOf(WatchPairResult(100, null, WatchPairError.NETWORK)), replies)
        assertEquals(100L, store.lastUnpairedGeneration)
    }

    @Test
    fun unpairStateWipesAndRemembersGeneration() {
        store.save(testPayload(generation = 10))
        handler.onPairingState(WatchPairingState(12, false).toBytes())
        assertEquals(1, wipes)
        assertEquals(12L, store.lastUnpairedGeneration)
        assertNull(store.account())
    }

    @Test
    fun unpairStateUnregistersFromTheGatewayBeforeTheWipe() {
        store.save(testPayload(generation = 10))
        handler.onPairingState(WatchPairingState(12, false).toBytes())
        assertEquals(listOf("unregister", "wipe"), events)
    }

    @Test
    fun unpairStateWithNoAccountSkipsTheGateway() {
        handler.onPairingState(WatchPairingState(12, false).toBytes())
        assertEquals(listOf("wipe"), events)
    }

    @Test
    fun staleUnpairDoesNotWipe() {
        store.save(testPayload(generation = 12))
        handler.onPairingState(WatchPairingState(11, false).toBytes())
        assertEquals(0, wipes)
        assertTrue(events.isEmpty())
        assertEquals("101", store.account()?.extension)
    }

    @Test
    fun pairedStateIsIgnored() {
        store.save(testPayload(generation = 12))
        handler.onPairingState(WatchPairingState(13, true).toBytes())
        assertEquals(0, wipes)
    }

    @Test
    fun malformedBytesAreIgnored() {
        handler.onPair("nope".toByteArray())
        handler.onPairingState("{".toByteArray())
        assertTrue(replies.isEmpty())
        assertEquals(0, wipes)
    }

    @Test
    fun unpairWithNothingHeldStillRemembersGeneration() {
        handler.onPairingState(WatchPairingState(20, false).toBytes())
        assertEquals(20L, store.lastUnpairedGeneration)
        handler.onPair(testPayload(generation = 20).toBytes())
        assertEquals(WatchPairError.REJECTED, replies.single().error)
        assertNull(store.account())
    }
}
