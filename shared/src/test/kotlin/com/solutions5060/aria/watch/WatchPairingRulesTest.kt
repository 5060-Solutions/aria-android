package com.solutions5060.aria.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun payload(
    version: Int = WatchAccountPayload.VERSION,
    generation: Long = 1,
    extension: String = "101",
) = WatchAccountPayload(
    version = version,
    generation = generation,
    apiUrl = "https://pbx.example.com",
    tenantDomain = "acme",
    extension = extension,
    sipPassword = "s3cret-pw",
    sipDomain = "acme.example.com",
    sipRegistrar = "sip.example.com",
    sipTransport = "tls",
    sipPort = 5061,
    displayName = "Ada",
    gatewayUrl = "https://push.example.com",
    voicemailAccess = "*97",
)

class WatchPairingRulesTest {
    @Test fun generationIncreasesAfterReinstall() =
        assertEquals(1_700_000_000_000L, WatchPairingRules.nextGeneration(0, 1_700_000_000_000L))

    @Test fun generationIncreasesWhenClockGoesBack() =
        assertEquals(501L, WatchPairingRules.nextGeneration(500, 400))

    @Test fun latePairAfterUnpairIsRejected() =
        assertFalse(WatchPairingRules.accept(payload(generation = 10), lastUnpairedGeneration = 10))

    @Test fun newerPairIsAccepted() =
        assertTrue(WatchPairingRules.accept(payload(generation = 11), lastUnpairedGeneration = 10))

    @Test fun unknownVersionIsRejected() = assertFalse(WatchPairingRules.accept(payload(version = 2), 0))

    @Test fun olderUnpairDoesNotWipeANewerPairing() =
        assertFalse(WatchPairingRules.mustWipe(WatchPairingState(9, false), heldGeneration = 10))

    @Test fun unpairWipes() = assertTrue(WatchPairingRules.mustWipe(WatchPairingState(10, false), 10))

    @Test fun unpairWipesWhenNothingIsHeld() = assertTrue(WatchPairingRules.mustWipe(WatchPairingState(1, false), null))

    @Test fun pairedStateNeverWipes() = assertFalse(WatchPairingRules.mustWipe(WatchPairingState(10, true), 10))

    @Test fun anotherAccountWipesFirst() =
        assertTrue(WatchPairingRules.needsWipeBefore(payload(extension = "102"), held = payload(extension = "101")))

    @Test fun sameAccountDoesNotWipe() =
        assertFalse(WatchPairingRules.needsWipeBefore(payload(generation = 5), held = payload(generation = 4)))

    @Test fun nothingHeldNeedsNoWipe() = assertFalse(WatchPairingRules.needsWipeBefore(payload(), held = null))
}
