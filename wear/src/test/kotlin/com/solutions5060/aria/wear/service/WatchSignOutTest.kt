package com.solutions5060.aria.wear.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WatchSignOutTest {
    @Test fun signOutFinishesWhenTheCallerIsCanceledDuringTheGatewayWait() = runTest {
        val steps = mutableListOf<String>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val caller = launch {
            WatchSignOut.signOutSteps(
                unregister = {
                    steps += "unregister"
                    delay(5_000)
                    steps += "unregister done"
                },
                tellPhone = { steps += "phone" },
                wipe = { steps += "wipe" },
                dispatcher = dispatcher,
            )
        }
        advanceTimeBy(1_000)
        caller.cancel()
        advanceUntilIdle()
        assertEquals(listOf("unregister", "unregister done", "phone", "wipe"), steps)
    }

    @Test fun stepsRunInOrder() = runTest {
        val steps = mutableListOf<String>()
        WatchSignOut.signOutSteps(
            unregister = { steps += "unregister" },
            tellPhone = { steps += "phone" },
            wipe = { steps += "wipe" },
            dispatcher = StandardTestDispatcher(testScheduler),
        )
        assertEquals(listOf("unregister", "phone", "wipe"), steps)
    }
}
