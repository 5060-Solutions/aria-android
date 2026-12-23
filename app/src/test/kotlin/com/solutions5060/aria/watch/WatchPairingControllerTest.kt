package com.solutions5060.aria.watch

import com.solutions5060.aria.pbx.DeviceRemoval
import com.solutions5060.aria.pbx.DeviceRemovals
import com.solutions5060.aria.pbx.PendingRemoval
import com.solutions5060.aria.pbx.PendingRemovalStore
import com.solutions5060.aria.pbx.RemovalAnswer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeWatchLink(var node: WatchNode? = WatchNode("n1", "Pixel Watch")) : WatchLink {
    class Sent(val nodeId: String, val path: String, val bytes: ByteArray)

    val sent = mutableListOf<Sent>()
    val states = mutableListOf<WatchPairingState>()
    var sendFails = false

    var publishing: suspend (WatchPairingState) -> Unit = {}
    var discovering: suspend () -> Unit = {}

    override suspend fun watchNode(): WatchNode? {
        discovering()
        return node
    }

    /** More reachable watches after [node]. */
    var others = listOf<WatchNode>()

    override suspend fun reachableNodes(): List<WatchNode> = listOfNotNull(node) + others

    override suspend fun send(nodeId: String, path: String, bytes: ByteArray) {
        if (sendFails) throw java.io.IOException("out of reach")
        sent += Sent(nodeId, path, bytes)
    }

    override suspend fun putState(state: WatchPairingState) {
        publishing(state)
        states += state
    }
}

private fun payload() = WatchAccountPayload(
    version = WatchAccountPayload.VERSION,
    generation = 0,
    apiUrl = "https://pbx.example.com",
    tenantDomain = "acme",
    extension = "101",
    sipPassword = "s3cret-pw",
    sipDomain = "acme.example.com",
    sipRegistrar = null,
    sipTransport = "tls",
    sipPort = 5061,
    displayName = "Ada",
    gatewayUrl = null,
    voicemailAccess = null,
)

private class MemoryStore : WatchPairingStore {
    override var generation = 0L
    override var deviceId: String? = null
    override var paired = false
    override var watchName: String? = null
    override var nodeId: String? = null
    override var lastSeq = 0L
}

@OptIn(ExperimentalCoroutinesApi::class)
class WatchPairingControllerTest {
    private val link = FakeWatchLink()
    private val store = MemoryStore()
    private val unregistered = mutableListOf<String>()
    private var account: WatchAccountPayload? = payload()
    private var unlocked = true

    private lateinit var scope: kotlinx.coroutines.CoroutineScope

    private fun TestScope.controller(): WatchPairingController {
        scope = this
        return build()
    }

    private fun build() = WatchPairingController(
        link = link,
        store = store,
        account = { generation -> account?.copy(generation = generation) },
        mayShareAccount = { unlocked && account != null },
        unregisterOnPbx = { unregistered += it },
        clock = { 1_000L },
        scope = scope,
    )

    @Test fun discoveryCannotOverwriteAnInProgressPairingOrItsFailure() = runTest {
        val c = controller()
        val delayed = kotlinx.coroutines.CompletableDeferred<Unit>()
        link.discovering = { delayed.await() }
        val refresh = launch { c.refresh() }
        runCurrent()
        val pair = launch { c.pair("n1") }
        runCurrent()
        delayed.complete(Unit)
        refresh.join()
        assertEquals(WatchPairingStatus.Pairing, c.status.value)
        c.onPairResult("n1", WatchPairResult(store.generation, null, WatchPairError.NETWORK))
        pair.join()
        assertEquals(WatchPairingStatus.Failed(WatchPairError.NETWORK), c.status.value)
    }

    @Test fun aDifferentWatchCannotConfirmOrClearThePairing() = runTest {
        val c = controller()
        val pair = launch { c.pair("n1") }
        runCurrent()
        c.onPairResult("n2", WatchPairResult(store.generation, "other", null))
        runCurrent()
        assertEquals(WatchPairingStatus.Pairing, c.status.value)
        c.onPairResult("n1", WatchPairResult(store.generation, "current", null))
        pair.join()
        assertEquals("current", store.deviceId)
        assertFalse(c.onWatchSignedOut("n2", WatchPairingState(store.generation, false)))
        assertTrue(store.paired)
        assertTrue(c.onWatchSignedOut("n1", WatchPairingState(store.generation, false)))
    }

    @Test fun aStaleSetupActionOnALockedPhoneCannotReplaceAnExistingPairing() = runTest {
        store.paired = true
        store.nodeId = "n1"
        store.deviceId = "existing"
        val c = controller()
        link.discovering = { unlocked = false }
        c.pair()
        assertTrue(store.paired)
        assertTrue(unregistered.isEmpty())
        assertTrue(link.sent.isEmpty())
        assertTrue(link.states.isEmpty())
    }

    @Test fun disconnectingBeforeConfirmationDoesNotReplaceTheSavedWatchWithAnotherOne() = runTest {
        store.paired = true
        store.nodeId = "old"
        store.watchName = "Pixel Watch"
        store.deviceId = "previous"
        val c = controller()
        c.pair("old")
        assertEquals(WatchPairingStatus.Paired("Pixel Watch", WatchPairError.NETWORK), c.status.value)
        assertEquals("old", c.pairedNodeId)
        assertTrue(unregistered.isEmpty())
        assertTrue(link.sent.isEmpty())
    }

    @Test fun noWatchNodeShowsNoWatch() = runTest {
        link.node = null
        val c = controller()
        c.refresh()
        assertEquals(WatchPairingStatus.NoWatch, c.status.value)
        c.pair()
        assertTrue(link.sent.isEmpty())
    }

    @Test fun refreshShowsOffWhenNotPaired() = runTest {
        val c = controller()
        c.refresh()
        assertEquals(WatchPairingStatus.Off, c.status.value)
    }

    @Test fun pairSendsPayloadWithNewGeneration() = runTest {
        val c = controller()
        val job = launch { c.pair() }
        runCurrent()
        val sent = link.sent.single()
        assertEquals(WatchPaths.PAIR, sent.path)
        assertEquals("n1", sent.nodeId)
        val expected = WatchPairingRules.nextGeneration(0, 1_000L)
        assertEquals(expected, WatchAccountPayload.fromBytes(sent.bytes)!!.generation)
        assertEquals(expected, store.generation)
        assertEquals(WatchPairingStatus.Pairing, c.status.value)
        c.onPairResult("n1", WatchPairResult(expected, "dev-w", null))
        job.join()
    }

    @Test fun pairResultForCurrentGenerationMarksPaired() = runTest {
        val c = controller()
        val job = launch { c.pair() }
        runCurrent()
        c.onPairResult("n1", WatchPairResult(store.generation, "dev-w", null))
        job.join()
        assertEquals("dev-w", store.deviceId)
        assertEquals("n1", store.nodeId)
        assertTrue(store.paired)
        assertEquals(WatchPairingStatus.Paired("Pixel Watch"), c.status.value)
        assertEquals(WatchPairingState(store.generation, true), link.states.last())
    }

    @Test fun pairResultForOldGenerationIsIgnored() = runTest {
        val c = controller()
        val job = launch { c.pair() }
        runCurrent()
        c.onPairResult("n1", WatchPairResult(store.generation - 1, "dev-old", null))
        runCurrent()
        assertNull(store.deviceId)
        assertEquals(WatchPairingStatus.Pairing, c.status.value)
        c.onPairResult("n1", WatchPairResult(store.generation, "dev-w", null))
        job.join()
        assertEquals("dev-w", store.deviceId)
    }

    @Test fun pairResultWithErrorShowsFailed() = runTest {
        val c = controller()
        val job = launch { c.pair() }
        runCurrent()
        c.onPairResult("n1", WatchPairResult(store.generation, null, WatchPairError.PLATFORM_UNSUPPORTED))
        job.join()
        assertEquals(WatchPairingStatus.Failed(WatchPairError.PLATFORM_UNSUPPORTED), c.status.value)
        assertFalse(store.paired)
    }

    @Test fun noResultWithinTimeoutFails() = runTest {
        val c = controller()
        val job = launch { c.pair() }
        runCurrent()
        advanceTimeBy(60_001)
        runCurrent()
        job.join()
        assertEquals(WatchPairingStatus.Failed(WatchPairError.NETWORK), c.status.value)
        assertFalse(store.paired)
    }

    @Test fun timeoutPublishesTheUnpairedState() = runTest {
        val c = controller()
        val job = launch { c.pair() }
        runCurrent()
        val generation = store.generation
        advanceTimeBy(60_001)
        job.join()
        assertEquals(WatchPairingState(generation, false), link.states.last())
    }

    @Test fun lateResultWithADeviceIsUnregistered() = runTest {
        val c = controller()
        val job = launch { c.pair() }
        runCurrent()
        val generation = store.generation
        advanceTimeBy(60_001)
        job.join()
        link.states.clear()
        c.onPairResult("n1", WatchPairResult(generation, "dev-w", null))
        runCurrent()
        assertNull(store.deviceId)
        assertFalse(store.paired)
        assertEquals(listOf("dev-w"), unregistered)
        assertEquals(WatchPairingState(generation, false), link.states.last())
        assertEquals(WatchPairingStatus.Failed(WatchPairError.NETWORK), c.status.value)
    }

    @Test fun aLateReplyDuringRetryRemovesOnlyTheReplacedDevice() = runTest {
        val c = controller()
        c.pair()
        val expired = store.generation
        link.states.clear()

        val retry = launch { c.pair() }
        runCurrent()
        val current = store.generation
        c.onPairResult("n1", WatchPairResult(expired, "old", null))
        runCurrent()
        c.onPairResult("n1", WatchPairResult(current, "current", null))
        retry.join()
        runCurrent()
        assertEquals(listOf("old"), unregistered)
        assertEquals(listOf(WatchPairingState(current, true)), link.states)
        assertEquals("current", store.deviceId)
        assertTrue(store.paired)
    }

    @Test fun aSetupTapDuringLateCleanupWaitsAndStillPairs() = runTest {
        val c = controller()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        link.publishing = { if (!it.paired) release.await() }
        c.onPairResult("n1", WatchPairResult(123L, "old", null))
        runCurrent()
        val retry = launch { assertTrue(c.pair()) }
        runCurrent()
        val sentWhileCleaning = link.sent.isNotEmpty()
        release.complete(Unit)
        runCurrent()
        c.onPairResult("n1", WatchPairResult(store.generation, "current", null))
        retry.join()

        assertFalse("a previous unpair must finish before the next handoff", sentWhileCleaning)
        assertEquals(listOf("old"), unregistered)
        assertEquals("current", store.deviceId)
        assertTrue(store.paired)
    }

    @Test fun lateErrorResultDoesNothingHarmful() = runTest {
        val c = controller()
        val job = launch { c.pair() }
        runCurrent()
        val generation = store.generation
        advanceTimeBy(60_001)
        job.join()
        link.states.clear()
        c.onPairResult("n1", WatchPairResult(generation, null, WatchPairError.PUSH_UNAVAILABLE))
        runCurrent()
        assertTrue(unregistered.isEmpty())
        assertTrue(link.states.isEmpty())
    }

    @Test fun resultForThePairedDeviceIsNotUnregistered() = runTest {
        store.deviceId = "dev-w"
        store.paired = true
        val c = controller()
        c.onPairResult("n1", WatchPairResult(store.generation, "dev-w", null))
        runCurrent()
        assertTrue(unregistered.isEmpty())
    }

    @Test fun notSignedInFailsWithoutSending() = runTest {
        account = null
        val c = controller()
        c.pair()
        assertTrue(link.sent.isEmpty())
        assertEquals(WatchPairingStatus.Failed(WatchPairError.SIGN_IN_FAILED), c.status.value)
    }

    @Test fun unpairUnregistersOnPbxThenPublishesState() = runTest {
        store.deviceId = "dev-w"
        store.paired = true
        store.generation = 50
        val c = controller()
        c.unpair()
        assertEquals(listOf("dev-w"), unregistered)
        assertEquals(WatchPairingState(WatchPairingRules.nextGeneration(50, 1_000L), false), link.states.last())
        assertNull(store.deviceId)
        assertFalse(store.paired)
        assertEquals(WatchPairingStatus.Off, c.status.value)
    }

    @Test fun unpairClearsThePairingEvenWhenThePbxAnswers502AndLeavesARetry() = runTest {
        store.deviceId = "dev-w"
        store.paired = true
        val pending = mutableMapOf<String, PendingRemoval>()
        val scheduled = mutableListOf<String>()
        val removals = DeviceRemovals(
            store = object : PendingRemovalStore {
                override fun save(removal: PendingRemoval) {
                    pending[removal.deviceId] = removal
                }
                override fun get(deviceId: String) = pending[deviceId]
                override fun clear(deviceId: String) {
                    pending.remove(deviceId)
                }
            },
            scheduler = { scheduled += it },
            attempt = { _, _, _ -> RemovalAnswer(DeviceRemoval.RETRY, "HTTP 502") },
        )
        val c = controller()
        c.unpair(unregister = { removals.request(PendingRemoval("https://pbx.example.com", it, "jwt")) })
        assertFalse(store.paired)
        assertNull(store.deviceId)
        assertEquals(listOf("dev-w"), scheduled)
        assertEquals(setOf("dev-w"), pending.keys)
    }

    @Test fun unpairForgetsTheWatchNode() = runTest {
        store.deviceId = "dev-w"
        store.paired = true
        store.nodeId = "n1"
        controller().unpair()
        assertNull(store.nodeId)
    }

    @Test fun unpairDoesNothingWhenNoWatchWasPaired() = runTest {
        store.generation = 50
        val c = controller()
        c.unpair()
        assertTrue(unregistered.isEmpty())
        assertTrue(link.states.isEmpty())
        assertEquals(50L, store.generation)
    }

    @Test fun unpairDuringPairingStillTellsTheWatchToForget() = runTest {
        val c = controller()
        val job = launch { c.pair() }
        runCurrent()
        c.unpair()
        assertFalse(link.states.last().paired)
        job.cancel()
    }

    @Test fun pairedWatchReachableChecksThePairedNode() {
        assertTrue(pairedWatchReachable("n1", listOf("n2", "n1")))
        assertFalse(pairedWatchReachable("n1", listOf("n2")))
        assertFalse(pairedWatchReachable("n1", emptyList()))
        // Paired before the node id was kept: any reachable watch counts.
        assertTrue(pairedWatchReachable(null, listOf("n2")))
        assertFalse(pairedWatchReachable(null, emptyList()))
    }

    @Test fun unpairWithWatchOutOfReachStillUnregisters() = runTest {
        store.deviceId = "dev-w"
        store.paired = true
        link.sendFails = true
        val c = controller()
        c.unpair()
        assertEquals(listOf("dev-w"), unregistered)
        assertEquals(1, link.states.size)
        assertFalse(link.states.single().paired)
    }

    @Test fun unpairUsesTheCapturedUnregisterOverride() = runTest {
        store.deviceId = "dev-w"
        val captured = mutableListOf<String>()
        controller().unpair(unregister = { captured += it })
        assertEquals(listOf("dev-w"), captured)
        assertTrue(unregistered.isEmpty())
    }

    @Test fun unpairKeepsGoingWhenUnregisterThrows() = runTest {
        store.deviceId = "dev-w"
        store.paired = true
        val c = controller()
        c.unpair(unregister = { error("offline") })
        assertEquals(1, link.states.size)
        assertNull(store.deviceId)
        assertFalse(store.paired)
    }

    @Test fun sendFailureLeavesSwitchOff() = runTest {
        link.sendFails = true
        val c = controller()
        c.pair()
        assertEquals(WatchPairingStatus.Failed(WatchPairError.NETWORK), c.status.value)
        assertFalse(store.paired)
    }

    @Test fun watchSignedOutTurnsSwitchOff() = runTest {
        store.deviceId = "dev-w"
        store.paired = true
        store.generation = 7
        store.watchName = "Pixel Watch"
        val c = controller()
        c.refresh()
        assertEquals(WatchPairingStatus.Paired("Pixel Watch"), c.status.value)
        // True: the listener then turns automatic setup off for that watch.
        assertTrue(c.onWatchSignedOut("n1", WatchPairingState(7, false)))
        assertFalse(store.paired)
        assertNull(store.deviceId)
        assertEquals(WatchPairingStatus.Off, c.status.value)
    }

    @Test fun olderWatchSignedOutDoesNotUnpairANewerPairing() = runTest {
        store.deviceId = "dev-w"
        store.paired = true
        store.generation = 9
        store.watchName = "Pixel Watch"
        val c = controller()
        assertFalse(c.onWatchSignedOut("n1", WatchPairingState(8, false)))
        assertTrue(store.paired)
    }

    @Test fun pairWithANodeIdPairsThatWatch() = runTest {
        link.others = listOf(WatchNode("n2", "Galaxy Watch7"))
        val c = controller()
        val job = launch { c.pair("n2") }
        runCurrent()
        assertEquals("n2", link.sent.single().nodeId)
        c.onPairResult("n2", WatchPairResult(store.generation, "dev-w", null))
        job.join()
        assertEquals("n2", store.nodeId)
        assertEquals("Galaxy Watch7", store.watchName)
        assertEquals(WatchPairingStatus.Paired("Galaxy Watch7"), c.status.value)
    }

    @Test fun pairWithANodeIdOutOfReachFails() = runTest {
        val c = controller()
        c.pair("gone")
        assertTrue(link.sent.isEmpty())
        assertEquals(WatchPairingStatus.Failed(WatchPairError.NETWORK), c.status.value)
    }

    @Test fun aSecondTapWhilePairingJoinsTheFirst() = runTest {
        val c = controller()
        val first = launch { c.pair("n1") }
        runCurrent()
        val second = launch { c.pair("n1") }
        runCurrent()
        assertEquals(1, link.sent.size)
        c.onPairResult("n1", WatchPairResult(store.generation, "dev-w", null))
        first.join()
        second.join()
        assertEquals(1, link.sent.size)
        assertEquals(WatchPairingStatus.Paired("Pixel Watch"), c.status.value)
    }

    @Test fun pairingWhilePairedRemovesTheOldDeviceFirst() = runTest {
        store.paired = true
        store.deviceId = "dev-old"
        store.nodeId = "n1"
        val c = controller()
        val job = launch { c.pair("n1") }
        runCurrent()
        assertEquals(listOf("dev-old"), unregistered)
        assertFalse(link.states.first().paired)
        c.onPairResult("n1", WatchPairResult(store.generation, "dev-new", null))
        job.join()
        assertEquals("dev-new", store.deviceId)
        assertEquals(WatchPairingStatus.Paired("Pixel Watch"), c.status.value)
    }

    @Test fun turningOffDuringPairingEndsItQuietly() = runTest {
        val c = controller()
        val job = launch { c.pair("n1") }
        runCurrent()
        c.unpair()
        job.join()
        assertFalse(job.isCancelled)
        assertEquals(WatchPairingStatus.Off, c.status.value)
        assertFalse(store.paired)
    }

    @Test fun aJoinedPairReportsThatItDidNotRun() = runTest {
        val c = controller()
        var firstRan: Boolean? = null
        var secondRan: Boolean? = null
        val first = launch { firstRan = c.pair("n1") }
        runCurrent()
        val second = launch { secondRan = c.pair("n1") }
        runCurrent()
        c.onPairResult("n1", WatchPairResult(store.generation, "dev-w", null))
        first.join()
        second.join()
        assertEquals(true, firstRan)
        assertEquals(false, secondRan)
    }
}
