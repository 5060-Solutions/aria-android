package com.solutions5060.aria.wear.glance

import org.junit.Assert.assertEquals
import org.junit.Test

class GlanceRefresherTest {
    private class FakeStore(var glance: WatchGlance = WatchGlance(0, 0, 0)) : GlanceStore {
        override fun load() = glance
        override fun save(glance: WatchGlance) {
            this.glance = glance
        }
        override var recentsSeenAt: String? = null
    }

    private fun refresher(
        store: GlanceStore,
        voicemail: () -> Int = { 0 },
        missed: (String?) -> Int = { 0 },
        messages: () -> Int = { 0 },
        changed: MutableList<WatchGlance>,
    ) = GlanceRefresher(store, voicemail, missed, messages, onChanged = { changed += it })

    @Test
    fun combinesTheThreeCounts() {
        val changed = mutableListOf<WatchGlance>()
        val store = FakeStore()
        val shown = refresher(store, { 2 }, { 1 }, { 3 }, changed).refresh()
        assertEquals(WatchGlance(2, 1, 3), shown)
        assertEquals(WatchGlance(2, 1, 3), store.glance)
        assertEquals(listOf(WatchGlance(2, 1, 3)), changed)
    }

    @Test
    fun failedPartKeepsStoredValue() {
        val changed = mutableListOf<WatchGlance>()
        val store = FakeStore(WatchGlance(5, 0, 0))
        val shown = refresher(store, { error("offline") }, { 1 }, { 0 }, changed).refresh()
        assertEquals(WatchGlance(5, 1, 0), shown)
    }

    @Test
    fun failedPartIsReported() {
        val failed = mutableListOf<String>()
        val r = GlanceRefresher(FakeStore(), { error("offline") }, { 0 }, { 0 }, onChanged = {}, onPartFailed = { part, _ -> failed += part })
        r.refresh()
        assertEquals(listOf("voicemail"), failed)
    }

    @Test
    fun unchangedGlanceDoesNotNotify() {
        val changed = mutableListOf<WatchGlance>()
        val r = refresher(FakeStore(), { 2 }, { 1 }, { 3 }, changed)
        r.refresh()
        r.refresh()
        assertEquals(1, changed.size)
    }

    @Test
    fun missedCallsAreCountedSinceTheLastSeen() {
        val store = FakeStore().apply { recentsSeenAt = "2026-12-05T10:00:00Z" }
        var asked: String? = null
        refresher(store, missed = { asked = it; 0 }, changed = mutableListOf()).refresh()
        assertEquals("2026-12-05T10:00:00Z", asked)
    }
}

class RefreshGateTest {
    @Test fun dueWhenNeverRefreshed() = assertEquals(true, RefreshGate.due(0L, 1_800_000_000_000L, 900_000L))

    @Test fun notDueInsideTheInterval() = assertEquals(false, RefreshGate.due(1_000L, 500_000L, 900_000L))

    @Test fun dueAtTheInterval() = assertEquals(true, RefreshGate.due(1_000L, 901_000L, 900_000L))

    @Test fun dueWhenTheClockWentBack() = assertEquals(true, RefreshGate.due(5_000_000L, 1_000L, 900_000L))
}

class GlanceStoreUpdateTest {
    private class Store(var glance: WatchGlance = WatchGlance(1, 2, 3)) : GlanceStore {
        override fun load() = glance
        override fun save(glance: WatchGlance) {
            this.glance = glance
        }
        override var recentsSeenAt: String? = null
    }

    @Test fun changesOneFieldAndKeepsTheRest() {
        val store = Store()
        assertEquals(true, store.updateStored { it.copy(missedCalls = 0) })
        assertEquals(WatchGlance(1, 0, 3), store.glance)
    }

    @Test fun reportsNoChangeWhenTheValueIsTheSame() {
        assertEquals(false, Store().updateStored { it.copy(unreadVoicemail = 1) })
    }
}
