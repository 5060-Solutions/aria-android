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
        val registration = register()
        val result = when (registration) {
            is WatchRegistrationResult.Registered ->
                WatchPairResult(generation, registration.pbxDeviceId, null)
            WatchRegistrationResult.PlatformUnsupported -> {
                wipe()
                WatchPairResult(generation, null, WatchPairError.PLATFORM_UNSUPPORTED)
            }
            WatchRegistrationResult.NeedsPairing -> {
                wipe()
                WatchPairResult(generation, null, WatchPairError.SIGN_IN_FAILED)
            }
            // On an older PBX a token is mandatory. A failed reply ends this pairing on the phone.
            WatchRegistrationResult.NoPushToken -> {
                wipe()
                WatchPairResult(generation, null, WatchPairError.PUSH_UNAVAILABLE)
            }
            is WatchRegistrationResult.Failed -> WatchPairResult(generation, null, registration.error)
        }
        // The phone sends an unpaired state on failure, but it can lose the link
        // before that state arrives. Never open Home on a rejected, half-saved login.
        if (registration is WatchRegistrationResult.Failed) forget(generation)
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
