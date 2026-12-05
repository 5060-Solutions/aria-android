package com.solutions5060.aria.wear.glance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchGlanceTest {
    private class MemoryStore : GlanceStore {
        private var glance = WatchGlance(0, 0, 0)
        override var recentsSeenAt: String? = null
        override fun load() = glance
        override fun save(glance: WatchGlance) { this.glance = glance }
    }

    @Test fun emptyStoreIsZero() {
        val store = MemoryStore()
        assertEquals(WatchGlance(0, 0, 0), store.load())
        assertNull(store.recentsSeenAt)
    }

    @Test fun savesAndLoads() {
        val store = MemoryStore()
        store.save(WatchGlance(2, 1, 3))
        store.recentsSeenAt = "2026-12-01T10:00:00Z"
        assertEquals(WatchGlance(2, 1, 3), store.load())
        assertEquals("2026-12-01T10:00:00Z", store.recentsSeenAt)
    }
}
