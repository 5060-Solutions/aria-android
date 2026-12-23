package com.solutions5060.aria.watch

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class RecordingLink(var nodes: List<WatchNode>) : WatchLink {
    val sent = mutableListOf<Triple<String, String, ByteArray>>()
    var sendFails = false
    override suspend fun watchNode(): WatchNode? = nodes.firstOrNull()
    override suspend fun reachableNodes(): List<WatchNode> = nodes
    override suspend fun send(nodeId: String, path: String, bytes: ByteArray) {
        if (sendFails) throw java.io.IOException("gone")
        sent += Triple(nodeId, path, bytes)
    }
    override suspend fun putState(state: WatchPairingState) = Unit
}

private class RecordingNotifier : WatchSetupNotifier {
    val events = mutableListOf<String>()
    var delivered = true
    override fun offer(watch: WatchNode): Boolean {
        events += "offer:${watch.id}:${watch.displayName}"
        return delivered
    }
    override fun settingUp(watch: WatchNode) {
        events += "setting-up:${watch.id}"
    }
    override fun failed(watch: WatchNode, error: WatchPairError?) {
        events += "failed:${watch.id}:$error"
    }
    override fun cancel() {
        events += "cancel"
    }
}

class WatchSetupRequestsTest {
    private val pixel = WatchNode("node-pixel", "Pixel Watch 3")
    private val link = RecordingLink(listOf(pixel))
    private val notifier = RecordingNotifier()
    private var signedIn = true
    private var canNotify = true
    private val pairCalls = mutableListOf<String>()
    private var pairOutcome: WatchPairingStatus = WatchPairingStatus.Paired("Pixel Watch 3")
    private var pairFails = false
    private var pairing = false

    private val requests = WatchSetupRequests(
        link = link,
        signedIn = { signedIn },
        canNotify = { canNotify },
        notifier = notifier,
        pair = { nodeId ->
            pairCalls += nodeId
            if (pairFails) throw IllegalStateException("boom")
            pairOutcome
        },
        pairing = { pairing },
    )

    private fun answers() = link.sent.map { (node, path, bytes) -> Triple(node, path, WatchSetupAnswer.fromBytes(bytes)) }

    @Test fun aSetupRequestPostsTheNotificationAndNeverPairs() = runTest {
        requests.onSetupRequest(pixel.id)
        assertEquals(listOf("offer:node-pixel:Pixel Watch 3"), notifier.events)
        assertEquals(listOf(Triple(pixel.id, WatchPaths.SETUP_REQUEST_RESULT, WatchSetupAnswer.NOTIFIED)), answers())
        assertTrue(pairCalls.isEmpty())
    }

    @Test fun withoutNotificationsTheWatchIsToldToOpenThePhone() = runTest {
        canNotify = false
        requests.onSetupRequest(pixel.id)
        assertTrue(notifier.events.isEmpty())
        assertEquals(listOf(Triple(pixel.id, WatchPaths.SETUP_REQUEST_RESULT, WatchSetupAnswer.OPEN_PHONE)), answers())
        assertTrue(pairCalls.isEmpty())
    }

    @Test fun signedOutTheWatchIsToldToOpenThePhone() = runTest {
        signedIn = false
        requests.onSetupRequest(pixel.id)
        assertTrue(notifier.events.isEmpty())
        assertEquals(WatchSetupAnswer.OPEN_PHONE, answers().single().third)
    }

    @Test fun aWatchOutOfReachStillGetsTheNotificationWithoutAName() = runTest {
        link.nodes = emptyList()
        requests.onSetupRequest("node-other")
        assertEquals(listOf("offer:node-other:"), notifier.events)
    }

    @Test fun aLostAnswerIsNotAnError() = runTest {
        link.sendFails = true
        requests.onSetupRequest(pixel.id)
        assertEquals(listOf("offer:node-pixel:Pixel Watch 3"), notifier.events)
    }

    @Test fun theActionPairsTheWatchThatAsked() = runTest {
        requests.onSetUpTapped(pixel.id, pixel.displayName)
        assertEquals(listOf(pixel.id), pairCalls)
        assertEquals(listOf("setting-up:node-pixel", "cancel"), notifier.events)
    }

    @Test fun aFailedPairingSaysWhyOnTheNotification() = runTest {
        pairOutcome = WatchPairingStatus.Failed(WatchPairError.PUSH_UNAVAILABLE)
        requests.onSetUpTapped(pixel.id, pixel.displayName)
        assertEquals(listOf("setting-up:node-pixel", "failed:node-pixel:PUSH_UNAVAILABLE"), notifier.events)
    }

    @Test fun aWatchThatWentAwayIsAFailure() = runTest {
        pairOutcome = WatchPairingStatus.NoWatch
        requests.onSetUpTapped(pixel.id, pixel.displayName)
        assertEquals(listOf("setting-up:node-pixel", "failed:node-pixel:NETWORK"), notifier.events)
    }

    @Test fun aRequestDuringAPairingLeavesItsProgressAlone() = runTest {
        pairing = true
        requests.onSetupRequest(pixel.id)
        assertTrue(notifier.events.isEmpty())
        assertEquals(WatchSetupAnswer.OPEN_PHONE, answers().single().third)
    }

    @Test fun permissionLostWhilePostingSendsTheUserToSettings() = runTest {
        notifier.delivered = false
        requests.onSetupRequest(pixel.id)
        assertEquals(WatchSetupAnswer.OPEN_PHONE, answers().single().third)
        assertTrue(pairCalls.isEmpty())
    }

    @Test fun turnedOffWhileSettingUpClearsTheNotification() = runTest {
        pairOutcome = WatchPairingStatus.Off
        requests.onSetUpTapped(pixel.id, pixel.displayName)
        assertEquals(listOf("setting-up:node-pixel", "cancel"), notifier.events)
    }

    @Test fun anErrorNeverLeavesTheProgressNotification() = runTest {
        pairFails = true
        try {
            requests.onSetUpTapped(pixel.id, pixel.displayName)
        } catch (_: IllegalStateException) {
        }
        assertEquals(listOf("setting-up:node-pixel", "cancel"), notifier.events)
    }
}
