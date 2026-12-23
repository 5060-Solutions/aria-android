package com.solutions5060.aria.wear.account

import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.watch.WatchSetupAnswer
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WatchSetupRecoveryTest {
    private val old = SetupPhone("paired", supportsSetup = false)
    private val ready = old.copy(supportsSetup = true)
    private var phone: SetupPhone? = old
    private val listings = mutableListOf<String>()
    private val requests = mutableListOf<String>()

    private fun coordinator(
        discover: suspend () -> SetupPhone? = { phone },
        store: suspend (String) -> Unit = { listings.add(it) },
    ) = WatchSetupAsker(
        findPhone = discover,
        send = { node, path, bytes ->
            assertEquals(WatchPaths.SETUP_REQUEST, path)
            assertTrue(bytes.isEmpty())
            requests += node
        },
        openPlay = store,
    )

    @Test fun discoveryAndReconnectionNeverLaunchPlayOrAskToSignIn() = runTest {
        val flow = coordinator()
        phone = null
        flow.refresh()
        assertEquals(SetupAsk.NO_PHONE, flow.state.value)
        phone = old
        flow.refresh()
        assertEquals(SetupAsk.NEEDS_APP, flow.state.value)
        phone = ready
        flow.refresh()
        assertEquals(SetupAsk.IDLE, flow.state.value)
        assertTrue(listings.isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test fun aTapOnAStaleButtonCannotSwitchBetweenInstallAndSetup() = runTest {
        val flow = coordinator()
        flow.refresh()
        flow.ask(SetupAsk.IDLE)
        assertEquals(SetupAsk.NEEDS_APP, flow.state.value)
        phone = ready
        flow.refresh()
        flow.ask(SetupAsk.NEEDS_APP)
        assertEquals(SetupAsk.IDLE, flow.state.value)
        assertTrue(listings.isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test fun beforeOpeningPlayConfirmTheSamePhoneStillNeedsAria() = runTest {
        val flow = coordinator()
        flow.refresh()
        phone = old.copy(id = "another")
        flow.ask(SetupAsk.NEEDS_APP)
        assertEquals(SetupAsk.NEEDS_APP, flow.state.value)
        phone = ready.copy(id = "another")
        flow.ask(SetupAsk.NEEDS_APP)
        assertEquals(SetupAsk.IDLE, flow.state.value)
        assertTrue(listings.isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test fun installOnThePhoneWhilePlayIsOpeningIsDetectedOnce() = runTest {
        val opened = CompletableDeferred<Unit>()
        val flow = coordinator(store = { listings += it; opened.await() })
        flow.refresh()
        val action = launch { flow.ask(SetupAsk.NEEDS_APP) }
        runCurrent()
        assertEquals(SetupAsk.OPENING_PLAY, flow.state.value)
        flow.ask(SetupAsk.NEEDS_APP)
        phone = ready
        flow.refresh()
        opened.complete(Unit)
        action.join()
        assertEquals(listOf(old.id), listings)
        assertEquals(SetupAsk.IDLE, flow.state.value)
        assertTrue(requests.isEmpty())
    }

    @Test fun removingThePhoneAppClearsItsAlertAndReinstallRestoresSetup() = runTest {
        phone = ready
        val flow = coordinator()
        flow.refresh()
        val request = launch { flow.ask(SetupAsk.IDLE) }
        runCurrent()
        flow.onAnswer(ready.id, WatchSetupAnswer.NOTIFIED)
        request.join()
        assertEquals(SetupAsk.CHECK_PHONE, flow.state.value)

        phone = old
        flow.refresh()
        assertEquals(SetupAsk.NEEDS_APP, flow.state.value)
        phone = ready
        flow.refresh()
        assertEquals(SetupAsk.IDLE, flow.state.value)
        assertTrue(listings.isEmpty())
        assertEquals(listOf(ready.id), requests)
    }

    @Test fun aMissingCompanionCannotReviveAnExpiredAlertOnTheSamePhone() = runTest {
        phone = ready
        val flow = coordinator()
        flow.refresh()
        flow.ask(SetupAsk.IDLE)
        assertEquals(SetupAsk.OPEN_PHONE, flow.state.value)
        phone = old
        flow.refresh()
        flow.onAnswer(ready.id, WatchSetupAnswer.NOTIFIED)
        assertEquals(SetupAsk.NEEDS_APP, flow.state.value)
    }

    @Test fun installationMayPrecedeTheCapabilityAnnouncement() = runTest {
        val flow = coordinator()
        flow.refresh()
        flow.ask(SetupAsk.NEEDS_APP)
        flow.refresh()
        assertEquals(SetupAsk.PLAY_OPENED, flow.state.value)
        val request = launch { flow.ask(SetupAsk.PLAY_OPENED) }
        runCurrent()
        flow.onAnswer("somewhere-else", WatchSetupAnswer.NOTIFIED)
        assertEquals(SetupAsk.SENDING, flow.state.value)
        flow.onAnswer(old.id, WatchSetupAnswer.OPEN_PHONE)
        request.join()
        flow.onAnswer(old.id, WatchSetupAnswer.NOTIFIED)
        phone = ready
        flow.refresh()
        assertEquals(SetupAsk.OPEN_PHONE, flow.state.value)
        assertEquals(listOf(old.id), requests)
        assertEquals(listOf(old.id), listings)
    }

    @Test fun failedStoreLaunchGivesManualInstructionsAndABoundedRetry() = runTest {
        val flow = coordinator(store = { throw IOException() })
        flow.refresh()
        flow.ask(SetupAsk.NEEDS_APP)
        flow.refresh()
        assertEquals(SetupAsk.PLAY_FAILED, flow.state.value)
        val action = launch { flow.ask(SetupAsk.PLAY_FAILED) }
        advanceTimeBy(3_001)
        assertTrue(action.isCompleted)
        assertEquals(SetupAsk.NEEDS_APP, flow.state.value)
        assertEquals(listOf(old.id), requests)
    }

    @Test fun aDisconnectedPhoneCannotAnswerAnExpiredRequest() = runTest {
        val flow = coordinator()
        phone = ready
        flow.ask(SetupAsk.IDLE)
        assertEquals(SetupAsk.OPEN_PHONE, flow.state.value)
        phone = null
        flow.refresh()
        flow.onAnswer(ready.id, WatchSetupAnswer.NOTIFIED)
        assertEquals(SetupAsk.NO_PHONE, flow.state.value)
    }

    @Test fun unavailablePlayServicesCanRecoverWithoutOpeningTheStore() = runTest {
        var offline = true
        val flow = coordinator(discover = { if (offline) throw IOException() else ready })
        flow.refresh()
        assertEquals(SetupAsk.LINK_ERROR, flow.state.value)
        flow.ask(SetupAsk.LINK_ERROR)
        assertEquals(SetupAsk.LINK_ERROR, flow.state.value)
        offline = false
        flow.refresh()
        assertEquals(SetupAsk.IDLE, flow.state.value)
        assertTrue(listings.isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test fun aSlowDiscoveryCannotReplaceAnAnswerFromThePhone() = runTest {
        val first = CompletableDeferred<SetupPhone?>()
        var lookups = 0
        val flow = coordinator(discover = { if (++lookups == 1) first.await() else ready })
        val stale = launch { flow.refresh() }
        runCurrent()
        val request = launch { flow.ask(SetupAsk.IDLE) }
        runCurrent()
        flow.onAnswer(ready.id, WatchSetupAnswer.NOTIFIED)
        request.join()
        first.complete(old)
        stale.join()
        assertEquals(SetupAsk.CHECK_PHONE, flow.state.value)
    }
}
