package com.solutions5060.aria.wear.account

import com.solutions5060.aria.watch.WatchAccountPayload
import com.solutions5060.aria.watch.WatchPairError
import com.solutions5060.aria.watch.WatchPairResult
import com.solutions5060.aria.watch.WatchPairingRules
import com.solutions5060.aria.watch.WatchPairingState

/**
 * Handles what the phone sends over the Data Layer: a pair message (sign in,
 * register, reply) and the pairing state (forget the account when the phone
 * unpairs). Both run synchronously on a Data Layer worker thread.
 */
class WatchPairingHandler(
    private val store: WatchAccountStore,
    private val register: () -> WatchRegistrationResult,
    private val wipe: () -> Unit,
    private val reply: (WatchPairResult) -> Unit,
    /** Best effort and bounded: removes this watch from the gateway while the credentials are still here. */
    private val unregisterGateway: () -> Unit = {},
) {
    fun onPair(bytes: ByteArray) {
        val payload = WatchAccountPayload.fromBytes(bytes) ?: return
        val generation = payload.generation
        // A delayed delivery from an earlier phone must not replace a newer pairing.
        if (generation < (store.heldGeneration ?: 0L) || !WatchPairingRules.accept(payload, store.lastUnpairedGeneration)) {
            reply(WatchPairResult(generation, null, WatchPairError.REJECTED))
            return
        }
        if (WatchPairingRules.needsWipeBefore(payload, store.account())) wipe()
        store.save(payload)
        val result = when (val registration = register()) {
            is WatchRegistrationResult.Registered ->
                WatchPairResult(generation, registration.pbxDeviceId, null)
            WatchRegistrationResult.PlatformUnsupported ->
                WatchPairResult(generation, null, WatchPairError.PLATFORM_UNSUPPORTED)
            WatchRegistrationResult.NeedsPairing ->
                WatchPairResult(generation, null, WatchPairError.SIGN_IN_FAILED)
            WatchRegistrationResult.NoPushToken ->
                WatchPairResult(generation, null, WatchPairError.PUSH_UNAVAILABLE)
            is WatchRegistrationResult.Failed -> WatchPairResult(generation, null, registration.error)
        }
        // A phone that loses the connection cannot confirm the failed attempt.
        // Forget it here so late delivery cannot sign the watch back in.
        if (result.error != null) forget(generation)
        reply(result)
    }

    fun onPairingState(bytes: ByteArray) {
        val state = WatchPairingState.fromBytes(bytes) ?: return
        if (!WatchPairingRules.mustWipe(state, store.heldGeneration)) return
        if (store.account() != null) unregisterGateway()
        forget(state.generation)
    }

    private fun forget(generation: Long) {
        wipe()
        store.lastUnpairedGeneration = maxOf(store.lastUnpairedGeneration, generation)
    }
}
