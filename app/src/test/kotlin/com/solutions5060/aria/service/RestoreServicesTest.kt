package com.solutions5060.aria.service

import com.google.android.gms.common.ConnectionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RestoreServicesTest {
    @Test fun healthyAndUnsupportedPhonesDoNotWait() = runTest {
        for (status in listOf(
            ConnectionResult.SUCCESS, ConnectionResult.SERVICE_MISSING,
            ConnectionResult.SERVICE_DISABLED, ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED,
        )) {
            val supported = status == ConnectionResult.SUCCESS
            assertEquals(supported, RestoreServices.canStart(status))
            assertEquals(supported, RestoreServices.awaitReady({ true }) { status })
        }
        assertEquals(0L, currentTime)
    }

    @Test fun updatingDuringSetupCanSucceedOnTheSameAttempt() = runTest {
        assertTrue(RestoreServices.canStart(ConnectionResult.SERVICE_UPDATING))
        var checks = 0
        val ready = RestoreServices.awaitReady({ true }) {
            if (++checks < 3) ConnectionResult.SERVICE_UPDATING else ConnectionResult.SUCCESS
        }
        assertTrue(ready)
        assertEquals(3, checks)
        assertEquals(1_000L, currentTime)
    }

    @Test fun aLongUpdateIsBoundedAndTheNextAttemptStartsFresh() = runTest {
        assertFalse(RestoreServices.awaitReady({ true }) { ConnectionResult.SERVICE_UPDATING })
        assertEquals(5_000L, currentTime)
        assertTrue(RestoreServices.awaitReady({ true }) { ConnectionResult.SUCCESS })
        assertEquals(5_000L, currentTime)
    }

    @Test fun choosingManualSetupWhileWaitingPreventsAnyMoreLookups() = runTest {
        var epoch = 1
        var checks = 0
        val restore = async {
            RestoreServices.awaitReady({ epoch == 1 }) {
                if (++checks == 1) ConnectionResult.SERVICE_UPDATING else ConnectionResult.SUCCESS
            }
        }
        runCurrent()
        epoch++
        assertFalse(restore.await())
        assertEquals(1, checks)
    }

    @Test fun aCancelledBackupJobCannotWakeUpForAnotherAttempt() = runTest {
        var checks = 0
        val restore = async {
            RestoreServices.awaitReady({ true }) { checks++; ConnectionResult.SERVICE_UPDATING }
        }
        runCurrent()
        restore.cancelAndJoin()
        advanceTimeBy(6_000)
        assertTrue(restore.isCancelled)
        assertEquals(1, checks)
    }
}
