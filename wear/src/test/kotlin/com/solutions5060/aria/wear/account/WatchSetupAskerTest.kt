package com.solutions5060.aria.wear.account

import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.watch.WatchSetupAnswer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WatchSetupAskerTest {
    private var phone: String? = "phone-1"
    private var sendFails = false
    private val sent = mutableListOf<Pair<String, String>>()

    private val asker = WatchSetupAsker(
        phoneNode = { phone },
        send = { node, path, _ ->
            if (sendFails) throw java.io.IOException("gone")
            sent += node to path
        },
        answerTimeoutMillis = 10_000L,
    )

    @Test fun startsIdle() {
        assertEquals(SetupAsk.IDLE, asker.state.value)
    }

    @Test fun asksThePhoneAppOverTheDataLayer() = runTest {
        val job = launch { asker.ask() }
        runCurrent()
        assertEquals(listOf("phone-1" to WatchPaths.SETUP_REQUEST), sent)
        assertEquals(SetupAsk.SENDING, asker.state.value)
        asker.onAnswer(WatchSetupAnswer.NOTIFIED)
        job.join()
        assertEquals(SetupAsk.CHECK_PHONE, asker.state.value)
    }

    @Test fun aPhoneThatCannotNotifySaysOpenThePhone() = runTest {
        val job = launch { asker.ask() }
        runCurrent()
        asker.onAnswer(WatchSetupAnswer.OPEN_PHONE)
        job.join()
        assertEquals(SetupAsk.OPEN_PHONE, asker.state.value)
    }

    @Test fun noPhoneWithAriaInReach() = runTest {
        phone = null
        asker.ask()
        assertEquals(SetupAsk.NO_PHONE, asker.state.value)
        assertEquals(emptyList<Pair<String, String>>(), sent)
    }

    @Test fun aFailedSendIsNoPhone() = runTest {
        sendFails = true
        asker.ask()
        assertEquals(SetupAsk.NO_PHONE, asker.state.value)
    }

    @Test fun noAnswerFallsBackToOpenThePhone() = runTest {
        // An older phone app ignores the request.
        val job = launch { asker.ask() }
        advanceTimeBy(10_001L)
        job.join()
        assertEquals(SetupAsk.OPEN_PHONE, asker.state.value)
    }

    @Test fun aLateAnswerStillUpdatesTheScreen() = runTest {
        val job = launch { asker.ask() }
        advanceTimeBy(10_001L)
        job.join()
        asker.onAnswer(WatchSetupAnswer.NOTIFIED)
        assertEquals(SetupAsk.CHECK_PHONE, asker.state.value)
    }

    @Test fun anAnswerNobodyAskedForIsIgnored() {
        asker.onAnswer(WatchSetupAnswer.NOTIFIED)
        assertEquals(SetupAsk.IDLE, asker.state.value)
    }

    @Test fun aSecondTapWhileSendingDoesNotSendTwice() = runTest {
        val first = launch { asker.ask() }
        runCurrent()
        asker.ask()
        assertEquals(1, sent.size)
        asker.onAnswer(WatchSetupAnswer.NOTIFIED)
        first.join()
    }

    @Test fun leavingTheScreenMidWaitLetsTheWatchAskAgain() = runTest {
        val job = launch { asker.ask() }
        runCurrent()
        job.cancel()
        job.join()
        assertEquals(SetupAsk.IDLE, asker.state.value)
        val again = launch { asker.ask() }
        runCurrent()
        assertEquals(2, sent.size)
        asker.onAnswer(WatchSetupAnswer.NOTIFIED)
        again.join()
        assertEquals(SetupAsk.CHECK_PHONE, asker.state.value)
    }
}
