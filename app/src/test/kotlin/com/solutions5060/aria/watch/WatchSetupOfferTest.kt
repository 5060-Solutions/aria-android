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
    private val paired = WatchPairingStatus.Paired(pixel.displayName)

    @Test fun afterReinstallOnlyTheKnownWatchCanBeSetUpAgain() {
        val nearby = listOf(galaxy, pixel)
        assertEquals(
            WatchSettingsStatus.Paired(pixel.displayName, reconnect = pixel),
            WatchSetupRules.settings(nearby, nearby, paired, pairedNodeId = pixel.id),
        )
        assertEquals(
            WatchSettingsStatus.Paired(pixel.displayName, install = pixel),
            WatchSetupRules.settings(listOf(galaxy), nearby, paired, pairedNodeId = pixel.id),
        )
    }

    @Test fun aDifferentWatchWithTheSameNameCannotInheritAStoredPairing() {
        val nearby = listOf(pixel.copy(id = "unrelated"))
        assertEquals(
            WatchSettingsStatus.Paired(pixel.displayName),
            WatchSetupRules.settings(nearby, nearby, paired, pairedNodeId = pixel.id),
        )
    }

    @Test fun noReconnectWhileSignedOutOrDuringFailedDiscovery() {
        val nearby = listOf(pixel)
        val expected = WatchSettingsStatus.Paired(pixel.displayName)
        assertEquals(expected, WatchSetupRules.settings(nearby, nearby, paired, signedIn = false, pairedNodeId = pixel.id))
        assertEquals(expected, WatchSetupRules.settings(emptyList(), nearby, paired, pairedNodeId = pixel.id, unavailable = true))
        assertEquals(
            WatchSettingsStatus.Unavailable,
            WatchSetupRules.settings(emptyList(), nearby, WatchPairingStatus.Off, unavailable = true),
        )
        assertEquals(
            WatchSettingsStatus.SettingUp,
            WatchSetupRules.settings(emptyList(), emptyList(), WatchPairingStatus.Pairing, unavailable = true),
        )
    }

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

    @Test fun aWatchWithoutTheAppGetsAnInstallCard() {
        val card = WatchSetupRules.card(emptyList(), WatchPairingStatus.NoWatch, emptySet(), connected = listOf(pixel))
        assertEquals(WatchSetupCard(pixel, busy = false, error = null, installed = false), card)
    }

    @Test fun aWatchWithTheAppComesBeforeAnInstallOffer() {
        val card = WatchSetupRules.card(listOf(galaxy), WatchPairingStatus.Off, emptySet(), connected = listOf(pixel, galaxy))
        assertEquals(WatchSetupCard(galaxy, busy = false, error = null, installed = true), card)
    }

    @Test fun notNowOnTheInstallCardIsRememberedPerWatch() {
        assertNull(WatchSetupRules.card(emptyList(), WatchPairingStatus.Off, setOf(pixel.id), connected = listOf(pixel)))
        val card = WatchSetupRules.card(emptyList(), WatchPairingStatus.Off, setOf(pixel.id), connected = listOf(pixel, galaxy))
        assertEquals(galaxy, card?.watch)
        assertFalse(card!!.installed)
    }

    @Test fun aPairedWatchHidesTheInstallCard() {
        assertNull(WatchSetupRules.card(emptyList(), WatchPairingStatus.Paired("Pixel Watch 3"), emptySet(), connected = listOf(galaxy)))
    }

    @Test fun noConnectedWatchShowsNoCard() {
        assertNull(WatchSetupRules.card(emptyList(), WatchPairingStatus.NoWatch, emptySet(), connected = emptyList()))
    }
}

class WatchSettingsStatusTest {
    @Test fun noWatchConnected() {
        assertEquals(WatchSettingsStatus.NoWatch, WatchSetupRules.settings(emptyList(), emptyList(), WatchPairingStatus.Off))
        assertEquals(WatchSettingsStatus.NoWatch, WatchSetupRules.settings(emptyList(), emptyList(), WatchPairingStatus.NoWatch))
    }

    @Test fun aConnectedWatchWithoutAria() {
        assertEquals(WatchSettingsStatus.NotInstalled(pixel), WatchSetupRules.settings(emptyList(), listOf(pixel), WatchPairingStatus.NoWatch))
    }

    @Test fun aWatchWithAriaIsReady() {
        assertEquals(WatchSettingsStatus.Ready(pixel), WatchSetupRules.settings(listOf(pixel), listOf(pixel), WatchPairingStatus.Off))
        // The one with Aria wins over one without.
        assertEquals(WatchSettingsStatus.Ready(galaxy), WatchSetupRules.settings(listOf(galaxy), listOf(pixel, galaxy), WatchPairingStatus.Off))
    }

    @Test fun aFailedSetupOffersTryAgain() {
        assertEquals(
            WatchSettingsStatus.Ready(pixel, WatchPairError.SIGN_IN_FAILED),
            WatchSetupRules.settings(listOf(pixel), listOf(pixel), WatchPairingStatus.Failed(WatchPairError.SIGN_IN_FAILED)),
        )
        assertEquals(
            WatchSettingsStatus.Ready(pixel, WatchPairError.NETWORK),
            WatchSetupRules.settings(listOf(pixel), listOf(pixel), WatchPairingStatus.Failed(null)),
        )
    }

    @Test fun signedOutAWatchWithAriaHasNoSetUp() {
        assertEquals(
            WatchSettingsStatus.SignInFirst(pixel),
            WatchSetupRules.settings(listOf(pixel), listOf(pixel), WatchPairingStatus.Off, signedIn = false),
        )
        // The other states do not depend on the account.
        assertEquals(WatchSettingsStatus.NoWatch, WatchSetupRules.settings(emptyList(), emptyList(), WatchPairingStatus.Off, signedIn = false))
        assertEquals(WatchSettingsStatus.NotInstalled(pixel), WatchSetupRules.settings(emptyList(), listOf(pixel), WatchPairingStatus.Off, signedIn = false))
    }

    @Test fun settingUp() {
        // Even if the watch drops out for a moment.
        assertEquals(WatchSettingsStatus.SettingUp, WatchSetupRules.settings(emptyList(), emptyList(), WatchPairingStatus.Pairing))
    }

    @Test fun pairedEvenWhenTheWatchIsAway() {
        val paired = WatchPairingStatus.Paired("Pixel Watch 3")
        assertEquals(WatchSettingsStatus.Paired("Pixel Watch 3"), WatchSetupRules.settings(emptyList(), emptyList(), paired))
        assertEquals(WatchSettingsStatus.Paired("Pixel Watch 3"), WatchSetupRules.settings(listOf(galaxy), listOf(galaxy), paired))
    }
}

class WatchAutoSetupRulesTest {
    private fun pick(
        watches: List<WatchNode> = listOf(pixel),
        status: WatchPairingStatus = WatchPairingStatus.Off,
        enabled: Boolean = true,
        signedIn: Boolean = true,
        unlocked: Boolean = true,
        dismissed: Set<String> = emptySet(),
        attempted: Set<String> = emptySet(),
    ) = WatchSetupRules.autoSetup(watches, status, enabled, signedIn, unlocked, dismissed, attempted)

    @Test fun aConnectedWatchWithAriaIsSetUp() {
        assertEquals(pixel, pick())
        assertEquals(pixel, pick(status = WatchPairingStatus.NoWatch))
    }

    @Test fun notWhenTurnedOff() = assertNull(pick(enabled = false))

    @Test fun onlyForTheSignedInAccount() = assertNull(pick(signedIn = false))

    @Test fun neverFromALockedPhone() = assertNull(pick(unlocked = false))

    @Test fun notWithoutAWatchWithAria() = assertNull(pick(watches = emptyList()))

    @Test fun notWhilePairedOrPairing() {
        assertNull(pick(status = WatchPairingStatus.Paired("Galaxy Watch7")))
        assertNull(pick(status = WatchPairingStatus.Pairing))
    }

    @Test fun notNowOrRemoveTurnsItOffForThatWatch() {
        assertNull(pick(dismissed = setOf(pixel.id)))
        assertEquals(galaxy, pick(watches = listOf(pixel, galaxy), dismissed = setOf(pixel.id)))
    }

    @Test fun eachWatchIsTriedOnce() = assertNull(pick(attempted = setOf(pixel.id)))

    @Test fun aFailureWaitsForTryAgain() {
        // Even one the user started by hand.
        assertNull(pick(status = WatchPairingStatus.Failed(WatchPairError.NETWORK)))
    }
}

private class MemoryAutoSetupSetting(initial: Boolean = true) : WatchAutoSetupSetting {
    override val enabled = MutableStateFlow(initial)
    override fun set(enabled: Boolean) {
        this.enabled.value = enabled
    }
}

class WatchAutoSetupTest {
    private val setting = MemoryAutoSetupSetting()
    private var signedIn = true
    private var unlocked = true
    private val dismissals = MemoryDismissals()
    private var status: WatchPairingStatus = WatchPairingStatus.Off
    private var result: (String) -> WatchPairingStatus = { id -> WatchPairingStatus.Paired(if (id == pixel.id) pixel.displayName else galaxy.displayName) }
    private val paired = mutableListOf<String>()
    private val notified = mutableListOf<WatchNode>()

    private val auto = WatchAutoSetup(
        setting = setting,
        signedIn = { signedIn },
        unlocked = { unlocked },
        dismissed = { dismissals.dismissed() },
        status = { status },
        pair = { id ->
            paired += id
            result(id).also { status = it }
        },
        notifyPaired = { notified += it },
    )

    @Test fun onByDefaultItSetsUpAndNotifies() = runTest {
        assertTrue(setting.enabled.value)
        assertEquals(pixel, auto.onWatches(listOf(pixel)))
        assertEquals(listOf(pixel.id), paired)
        assertEquals(listOf(pixel), notified)
    }

    @Test fun turnedOffItLeavesTheWatchAlone() = runTest {
        setting.set(false)
        assertNull(auto.onWatches(listOf(pixel)))
        assertTrue(paired.isEmpty())
        assertTrue(notified.isEmpty())
    }

    @Test fun signedOutOrLockedItWaits() = runTest {
        signedIn = false
        assertNull(auto.onWatches(listOf(pixel)))
        signedIn = true
        unlocked = false
        assertNull(auto.onWatches(listOf(pixel)))
        assertTrue(paired.isEmpty())
        // Once both hold, the same watch is set up: waiting did not use up its try.
        unlocked = true
        assertEquals(pixel, auto.onWatches(listOf(pixel)))
    }

    @Test fun aRemovedWatchIsNotSetUpRightBack() = runTest {
        auto.onWatches(listOf(pixel))
        // "Remove" in Settings: unpaired, and turned down for this watch.
        status = WatchPairingStatus.Off
        dismissals.dismiss(pixel.id)
        assertNull(auto.onWatches(listOf(pixel)))
        assertEquals(listOf(pixel.id), paired)
    }

    @Test fun aWatchSignedOutOnItselfIsNotSignedBackIn() = runTest {
        auto.onWatches(listOf(pixel))
        // A later run (nothing attempted yet), after the watch signed out: the listener turned it down.
        val later = WatchAutoSetup(setting, { true }, { true }, { dismissals.dismissed() }, { WatchPairingStatus.Off }, { id -> paired += id; WatchPairingStatus.Paired("") }, { notified += it })
        dismissals.dismiss(pixel.id)
        assertNull(later.onWatches(listOf(pixel)))
        assertEquals(listOf(pixel.id), paired)
    }

    @Test fun aFailureIsNotRetriedInALoopNorAnnounced() = runTest {
        result = { WatchPairingStatus.Failed(WatchPairError.NETWORK) }
        assertNull(auto.onWatches(listOf(pixel)))
        assertNull(auto.onWatches(listOf(pixel)))
        assertEquals(listOf(pixel.id), paired)
        assertTrue(notified.isEmpty())
    }

    @Test fun anotherWatchIsStillSetUp() = runTest {
        result = { WatchPairingStatus.Failed(WatchPairError.NETWORK) }
        auto.onWatches(listOf(pixel))
        // While the failure shows, nothing is set up on its own.
        result = { WatchPairingStatus.Paired(galaxy.displayName) }
        assertNull(auto.onWatches(listOf(pixel, galaxy)))
        // Once the status moves on (the controller refreshes to Off), the other watch is.
        status = WatchPairingStatus.Off
        assertEquals(galaxy, auto.onWatches(listOf(pixel, galaxy)))
        assertEquals(listOf(galaxy), notified)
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

    @Test fun theCardOffersAnInstallForAWatchWithoutAria() = runTest(UnconfinedTestDispatcher()) {
        val connected = MutableStateFlow(listOf(pixel))
        val card = WatchSetupOffer(watches, status, dismissals, pair = { paired += it }, connected = connected).card(backgroundScope)
        assertEquals(WatchSetupCard(pixel, busy = false, error = null, installed = false), card.value)
        // Aria arrives on the watch: the same card turns into Set up.
        watches.value = listOf(pixel)
        assertEquals(WatchSetupCard(pixel, busy = false, error = null, installed = true), card.value)
    }

    @Test fun notNowIsVisibleToAutomaticSetup() = runTest(UnconfinedTestDispatcher()) {
        val offer = offer()
        offer.notNow(pixel.id)
        assertEquals(setOf(pixel.id), offer.turnedDown.value)
    }

    @Test fun theCardItselfPairsNothingWithoutATap() = runTest(UnconfinedTestDispatcher()) {
        val card = offer().card(backgroundScope)
        watches.value = listOf(pixel, galaxy)
        assertEquals(pixel, card.value?.watch)
        assertTrue(paired.isEmpty())
    }
}
