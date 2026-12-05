package com.solutions5060.aria.wear.glance

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TileRefreshTest {
    private val now = 1_800_000_000_000L

    @Test fun completedRefreshAdvancesTheGate() = runTest {
        var marked: Long? = null
        val ran = TileRefresh.run(0L, now, 900_000L, 8_000L, { marked = it }) { delay(1_000) }
        assertTrue(ran)
        assertEquals(now, marked)
    }

    @Test fun timedOutRefreshLeavesTheGateOpen() = runTest {
        var marked: Long? = null
        val ran = TileRefresh.run(0L, now, 900_000L, 8_000L, { marked = it }) { delay(60_000) }
        assertFalse(ran)
        assertEquals(null, marked)
    }

    @Test fun failedRefreshLeavesTheGateOpen() = runTest {
        var marked: Long? = null
        val ran = TileRefresh.run(0L, now, 900_000L, 8_000L, { marked = it }) { error("offline") }
        assertFalse(ran)
        assertEquals(null, marked)
    }

    @Test fun notDueDoesNotRun() = runTest {
        var called = false
        val ran = TileRefresh.run(now - 1_000L, now, 900_000L, 8_000L, { }) { called = true }
        assertFalse(ran)
        assertFalse(called)
    }
}
