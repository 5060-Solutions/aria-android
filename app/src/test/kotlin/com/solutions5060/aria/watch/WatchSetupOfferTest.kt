package com.solutions5060.aria.watch

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Remembers "Not now" in memory, like the prefs file does across restarts. */
internal class MemoryDismissals(initial: Set<String> = emptySet()) : WatchSetupDismissals {
    val ids = initial.toMutableSet()
    override fun dismissed(): Set<String> = ids.toSet()
    override fun dismiss(nodeId: String) {
        ids += nodeId
    }
}

private val pixel = WatchNode("node-pixel", "Pixel Watch 3")
private val galaxy = WatchNode("node-galaxy", "Galaxy Watch7")

class WatchSetupRulesTest {
    @Test fun aWatchWithTheAppShowsTheCard() {
        assertEquals(WatchSetupCard(pixel, busy = false, error = null), WatchSetupRules.card(listOf(pixel), WatchPairingStatus.Off, emptySet()))
    }

    @Test fun noWatchWithTheAppShowsNoCard() {
        assertNull(WatchSetupRules.card(emptyList(), WatchPairingStatus.Off, emptySet()))
        assertNull(WatchSetupRules.card(emptyList(), WatchPairingStatus.NoWatch, emptySet()))
    }

    @Test fun aPairedWatchHidesTheCard() {
        assertNull(WatchSetupRules.card(listOf(pixel), WatchPairingStatus.Paired("Pixel Watch 3"), emptySet()))
        // Another watch showing up does not ask again while one is paired.
        assertNull(WatchSetupRules.card(listOf(galaxy), WatchPairingStatus.Paired("Pixel Watch 3"), emptySet()))
    }

    @Test fun notNowIsRememberedPerWatch() {
        assertNull(WatchSetupRules.card(listOf(pixel), WatchPairingStatus.Off, setOf(pixel.id)))
        assertEquals(galaxy, WatchSetupRules.card(listOf(pixel, galaxy), WatchPairingStatus.Off, setOf(pixel.id))?.watch)
    }

    @Test fun theCardShowsProgressAndFailure() {
        assertTrue(WatchSetupRules.card(listOf(pixel), WatchPairingStatus.Pairing, emptySet())!!.busy)
        val failed = WatchSetupRules.card(listOf(pixel), WatchPairingStatus.Failed(WatchPairError.NETWORK), emptySet())!!
        assertFalse(failed.busy)
        assertEquals(WatchPairError.NETWORK, failed.error)
    }

    @Test fun settingsShowWatchOnlyWithAWatchOrAPairing() {
        assertFalse(WatchSetupRules.showSettings(emptyList(), WatchPairingStatus.Off))
        assertFalse(WatchSetupRules.showSettings(emptyList(), WatchPairingStatus.NoWatch))
        assertTrue(WatchSetupRules.showSettings(listOf(pixel), WatchPairingStatus.Off))
        assertTrue(WatchSetupRules.showSettings(listOf(pixel), WatchPairingStatus.NoWatch))
        assertTrue(WatchSetupRules.showSettings(emptyList(), WatchPairingStatus.Paired("Pixel Watch 3")))
        // A pairing in progress keeps its row even if the watch drops out for a moment.
        assertTrue(WatchSetupRules.showSettings(emptyList(), WatchPairingStatus.Pairing))
    }

    @Test fun aNotNowWatchStillShowsTheSettingsRow() {
        assertTrue(WatchSetupRules.showSettings(listOf(pixel), WatchPairingStatus.Off))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WatchSetupOfferTest {
    private val watches = MutableStateFlow<List<WatchNode>>(emptyList())
    private val status = MutableStateFlow<WatchPairingStatus>(WatchPairingStatus.Off)
    private val dismissals = MemoryDismissals()
    private val paired = mutableListOf<String>()

    private fun offer() = WatchSetupOffer(watches, status, dismissals, pair = { paired += it })

    @Test fun theCardFollowsTheCapability() = runTest(UnconfinedTestDispatcher()) {
        val offer = offer()
        val card = offer.card(backgroundScope)
        assertNull(card.value)
        watches.value = listOf(pixel)
        assertEquals(pixel, card.value?.watch)
        watches.value = emptyList()
        assertNull(card.value)
    }

    @Test fun pairingHidesTheCard() = runTest(UnconfinedTestDispatcher()) {
        val card = offer().card(backgroundScope)
        watches.value = listOf(pixel)
        status.value = WatchPairingStatus.Paired("Pixel Watch 3")
        assertNull(card.value)
    }

    @Test fun notNowIsKeptAcrossRestarts() = runTest(UnconfinedTestDispatcher()) {
        watches.value = listOf(pixel)
        offer().notNow(pixel.id)
        assertEquals(setOf(pixel.id), dismissals.ids)
        // A new process reads the same store: the same watch is not asked about again.
        assertNull(offer().card(backgroundScope).value)
    }

    @Test fun notNowUpdatesTheCardAtOnce() = runTest(UnconfinedTestDispatcher()) {
        val offer = offer()
        val card = offer.card(backgroundScope)
        watches.value = listOf(pixel)
        offer.notNow(pixel.id)
        assertNull(card.value)
    }

    @Test fun aDifferentWatchIsAskedAgain() = runTest(UnconfinedTestDispatcher()) {
        dismissals.ids += pixel.id
        val card = offer().card(backgroundScope)
        watches.value = listOf(pixel)
        assertNull(card.value)
        watches.value = listOf(galaxy)
        assertEquals(galaxy, card.value?.watch)
    }

    @Test fun setUpPairsThatWatch() = runTest {
        offer().setUp(galaxy.id)
        assertEquals(listOf(galaxy.id), paired)
    }

    @Test fun nothingIsPairedWithoutATap() = runTest(UnconfinedTestDispatcher()) {
        val card = offer().card(backgroundScope)
        watches.value = listOf(pixel, galaxy)
        assertEquals(pixel, card.value?.watch)
        assertTrue(paired.isEmpty())
    }
}
