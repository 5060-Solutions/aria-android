package com.solutions5060.aria.wear.service

import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.solutions5060.aria.wear.account.WatchAccountStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test

class WatchPushWorkerTest {
    @Test
    fun queuedPushUpdateExitsWithoutSigningInAfterSignOut() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val store = WatchAccountStore(app)
        // Only a clean installation. Do not touch a live account or its token.
        assumeTrue(store.account() == null && store.gatewayDeviceId == null && store.pbxDeviceId == null)
        val manager = WorkManager.getInstance(app)
        val work = OneTimeWorkRequestBuilder<WatchPushWorker>().build()
        manager.enqueue(work)
        val outcome = withTimeout(20_000) {
            manager.getWorkInfoByIdFlow(work.id).first { it?.state?.isFinished == true }
        }
        assertEquals(WorkInfo.State.SUCCEEDED, outcome?.state)
        assertNull(store.gatewayDeviceId)
        assertNull(store.account())
        assertNull(store.pbxDeviceId)
    }
}
