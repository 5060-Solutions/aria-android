package com.solutions5060.aria.wear.service

import com.solutions5060.aria.pbx.AccountId
import com.solutions5060.aria.pbx.DeviceRemoval
import com.solutions5060.aria.pbx.DeviceRemovals
import com.solutions5060.aria.pbx.PendingRemoval
import com.solutions5060.aria.pbx.PendingRemovalStore
import com.solutions5060.aria.pbx.RemovalAnswer
import com.solutions5060.aria.wear.account.testPayload
import com.solutions5060.aria.wear.account.testStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

private class MemoryRemovalStore : PendingRemovalStore {
    val records = mutableMapOf<String, PendingRemoval>()
    override fun save(removal: PendingRemoval) {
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
        val removals = DeviceRemovals(
            store = store,
            scheduler = { scheduled += it },
            attempt = { _, _, _ -> RemovalAnswer(DeviceRemoval.RETRY, "HTTP 502") },
        )
        var wiped = false
        WatchSignOut.signOutSteps(
            unregister = {
                removals.request(PendingRemoval("https://pbx.example.com", "dev-w", "jwt"))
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

class WatchRemovalReauthTest {
    private val payload = testPayload()
    private fun owned(extension: String = payload.extension) = PendingRemoval(
        payload.apiUrl,
        "dev-w",
        "jwt",
        AccountId.of(payload.apiUrl, payload.tenantDomain, extension),
    )

    @Test fun theWatchSignsInAsTheAccountThatOwnsTheRemoval() {
        val urls = mutableListOf<String>()
        val provider = WatchSignOut.signInAs(testStore(payload)) { urls += it; "fresh" }
        assertEquals("fresh", provider(owned()))
        assertEquals(listOf(payload.apiUrl), urls)
    }

    @Test fun aDifferentAccountOnTheWatchDoesNot() {
        var signIns = 0
        val provider = WatchSignOut.signInAs(testStore(payload)) { signIns++; "fresh" }
        assertNull(provider(owned(extension = "202")))
        assertEquals(0, signIns)
    }

    @Test fun noAccountOnTheWatchDoesNot() {
        var signIns = 0
        val provider = WatchSignOut.signInAs(testStore(null)) { signIns++; "fresh" }
        assertNull(provider(owned()))
        assertEquals(0, signIns)
    }

    @Test fun aRemovalWithoutAnOwnerDoesNot() {
        var signIns = 0
        val provider = WatchSignOut.signInAs(testStore(payload)) { signIns++; "fresh" }
        assertNull(provider(owned().copy(account = null)))
        assertEquals(0, signIns)
    }
}
