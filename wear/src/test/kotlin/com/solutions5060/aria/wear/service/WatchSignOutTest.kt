package com.solutions5060.aria.wear.service

import com.solutions5060.aria.pbx.DeviceRemoval
import com.solutions5060.aria.pbx.DeviceRemovals
import com.solutions5060.aria.pbx.PendingRemoval
import com.solutions5060.aria.pbx.PendingRemovalStore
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

private class MemoryRemovalStore : com.solutions5060.aria.pbx.PendingRemovalStore {
    val records = mutableMapOf<String, com.solutions5060.aria.pbx.PendingRemoval>()
    override fun save(removal: com.solutions5060.aria.pbx.PendingRemoval) {
        records[removal.deviceId] = removal
    }
    override fun get(deviceId: String) = records[deviceId]
    override fun clear(deviceId: String) {
        records.remove(deviceId)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WatchSignOutRemovalTest {
    @Test fun theWipeRunsEvenWhenThePbxAnswers502AndLeavesAPendingRecord() = runTest {
        val store = MemoryRemovalStore()
        val scheduled = mutableListOf<String>()
        val removals = com.solutions5060.aria.pbx.DeviceRemovals(
            store = store,
            scheduler = { scheduled += it },
            attempt = { _, _, _ -> com.solutions5060.aria.pbx.DeviceRemoval.RETRY },
        )
        var wiped = false
        WatchSignOut.signOutSteps(
            unregister = {
                removals.request(com.solutions5060.aria.pbx.PendingRemoval("https://pbx.example.com", "dev-w", "jwt"))
            },
            tellPhone = { },
            wipe = { wiped = true },
            dispatcher = StandardTestDispatcher(testScheduler),
        )
        assertEquals(true, wiped)
        assertEquals(listOf("dev-w"), scheduled)
        assertEquals("dev-w", store.records.keys.single())
    }
}
