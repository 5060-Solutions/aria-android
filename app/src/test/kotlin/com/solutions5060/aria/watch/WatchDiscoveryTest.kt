package com.solutions5060.aria.watch

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchDiscoveryTest {
    private val watch = WatchNode("known", "Pixel Watch")
    private val second = WatchNode("second", "Galaxy Watch")
    private val discovery = WatchDiscovery()

    @Test fun aCapabilityTimeoutNeverOffersToInstallAnAlreadyInstalledApp() = runTest {
        discovery.refresh({ throw java.util.concurrent.TimeoutException() }, { listOf(watch) })
        assertEquals(WatchSnapshot(unavailable = true), discovery.snapshot.value)
        discovery.refresh({ listOf(watch) }, { listOf(watch) })
        assertEquals(WatchSnapshot(listOf(watch), listOf(watch)), discovery.snapshot.value)
    }

    @Test fun capabilityDiscoveryWorksWhenTheNodeListIsLateOrUnavailable() = runTest {
        discovery.refresh({ listOf(watch) }, { listOf(second) })
        assertEquals(listOf(second, watch), discovery.snapshot.value.connected)
        discovery.refresh({ listOf(watch) }, { error("offline") })
        assertEquals(WatchSnapshot(listOf(watch), listOf(watch)), discovery.snapshot.value)
        discovery.refresh({ emptyList() }, { error("offline") })
        assertTrue(discovery.snapshot.value.unavailable)
    }

    @Test fun installOfferRequiresBothASuccessfulQueryAndAConnectedNode() = runTest {
        discovery.refresh({ emptyList() }, { listOf(watch) })
        assertEquals(WatchSnapshot(emptyList(), listOf(watch)), discovery.snapshot.value)
        discovery.refresh({ emptyList() }, { emptyList() })
        assertEquals(WatchSnapshot(), discovery.snapshot.value)
    }

    @Test fun lateResultsCannotReplaceANewlyDetectedWatch() = runTest {
        val slow = CompletableDeferred<List<WatchNode>>()
        val checking = CompletableDeferred<Unit>()
        val pending = async { discovery.refresh({ checking.complete(Unit); slow.await() }, { listOf(watch) }) }
        checking.await()
        assertTrue(discovery.snapshot.value.checking)
        discovery.refresh({ listOf(second) }, { listOf(second) })
        slow.complete(emptyList())
        assertNull(pending.await())
        assertEquals(WatchSnapshot(listOf(second), listOf(second)), discovery.snapshot.value)
    }

    @Test fun cancellingDiscoveryRetainsTheLastSuccessfulResultAndEnablesRetry() = runTest {
        discovery.refresh({ listOf(watch) }, { listOf(watch) })
        val checking = CompletableDeferred<Unit>()
        val pending = async {
            discovery.refresh({ checking.complete(Unit); kotlinx.coroutines.awaitCancellation() }, { emptyList() })
        }
        checking.await()
        pending.cancelAndJoin()
        assertFalse(discovery.snapshot.value.checking)
        assertEquals(listOf(watch), discovery.snapshot.value.watches)
    }
}
