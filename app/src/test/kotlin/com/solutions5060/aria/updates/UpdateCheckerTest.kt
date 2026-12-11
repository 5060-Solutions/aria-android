package com.solutions5060.aria.updates

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    private class MemoryStore(var saved: UpdateState = UpdateState(), override var lastCheckMs: Long? = null) : UpdateStore {
        override fun load() = saved
        override fun save(state: UpdateState) {
            saved = state
        }
    }

    private class FakePlay(var available: Int? = null, var downloaded: Boolean = false) : PlayUpdateSource {
        var asked = 0
        override suspend fun availableVersionCode(): Int? {
            asked++
            return available
        }
        override suspend fun isDownloaded() = downloaded
    }

    private var now = 1_000_000L
    private var fetches = 0
    private var config: AppVersionConfig? = AppVersionConfig(7)
    private val source = UpdateConfigSource {
        fetches++
        config
    }

    private fun checker(store: UpdateStore, play: PlayUpdateSource, installed: Int = 10) =
        UpdateChecker(source, play, store, installed) { now }

    @Test
    fun aCheckReadsTheMinimumAndWhatPlayOffers() = runTest {
        val store = MemoryStore()
        val c = checker(store, FakePlay(available = 12))
        c.onForeground()
        assertEquals(UpdateState(minimumVersionCode = 7, availableVersionCode = 12), c.state.value)
        assertEquals(c.state.value, store.saved)
        assertEquals(now, store.lastCheckMs)
    }

    @Test
    fun aSecondForegroundTheSameDayDoesNotCheckAgain() = runTest {
        val play = FakePlay(available = 12)
        val c = checker(MemoryStore(), play)
        c.onForeground()
        now += UpdatePolicy.CHECK_INTERVAL_MS - 1
        c.onForeground()
        assertEquals(1, fetches)
        assertEquals(1, play.asked)
        now += 1
        c.onForeground()
        assertEquals(2, fetches)
    }

    @Test
    fun aNetworkFailureWithNothingKnownPromptsNothing() = runTest {
        config = null
        val store = MemoryStore()
        val c = checker(store, FakePlay(available = null), installed = 3)
        c.onForeground()
        assertFalse(UpdatePolicy.isRequired(3, c.state.value))
        assertFalse(UpdatePolicy.showBanner(3, c.state.value))
        // Not counted as today's check: the next foreground tries again.
        assertNull(store.lastCheckMs)
        config = AppVersionConfig(7)
        c.onForeground()
        assertTrue(UpdatePolicy.isRequired(3, c.state.value))
    }

    @Test
    fun aNetworkFailureKeepsTheLastMinimumRead() = runTest {
        config = null
        val c = checker(MemoryStore(UpdateState(minimumVersionCode = 7)), FakePlay())
        c.onForeground()
        assertEquals(7, c.state.value.minimumVersionCode)
    }

    @Test
    fun theStateSurvivesARestartWithinTheDay() = runTest {
        val store = MemoryStore()
        checker(store, FakePlay(available = 12)).onForeground()
        val restarted = checker(store, FakePlay(available = 99))
        restarted.onForeground()
        assertEquals(12, restarted.state.value.availableVersionCode)
        assertEquals(1, fetches)
    }

    @Test
    fun aDismissalIsRememberedForThatVersionOnly() = runTest {
        val store = MemoryStore()
        val play = FakePlay(available = 12)
        val c = checker(store, play)
        c.onForeground()
        c.dismissBanner()
        assertFalse(UpdatePolicy.showBanner(10, c.state.value))
        // Remembered across a restart.
        assertFalse(UpdatePolicy.showBanner(10, checker(store, play).state.value))
        // A newer version a day later shows again.
        now += UpdatePolicy.CHECK_INTERVAL_MS
        play.available = 13
        c.onForeground()
        assertTrue(UpdatePolicy.showBanner(10, c.state.value))
    }

    @Test
    fun aDownloadedUpdateIsNoticedOnEveryForeground() = runTest {
        val play = FakePlay(available = 12)
        val c = checker(MemoryStore(), play)
        c.onForeground()
        assertFalse(c.state.value.downloaded)
        play.downloaded = true
        c.onForeground()
        assertTrue(c.state.value.downloaded)
        assertEquals(1, fetches)
    }

    @Test
    fun noPlayMeansNoBanner() = runTest {
        // Sideloaded or internal builds: Play cannot be asked, so it reports nothing.
        val c = checker(MemoryStore(UpdateState(availableVersionCode = 12)), FakePlay(available = null))
        now += UpdatePolicy.CHECK_INTERVAL_MS
        c.onForeground()
        assertFalse(UpdatePolicy.showBanner(10, c.state.value))
    }

    @Test
    fun whileBlockedEveryForegroundChecksSoALoweredMinimumUnblocksAtOnce() = runTest {
        config = AppVersionConfig(12)
        val c = checker(MemoryStore(), FakePlay(), installed = 10)
        c.onForeground()
        assertTrue(UpdatePolicy.isRequired(10, c.state.value))
        config = AppVersionConfig(7)
        now += 60_000
        c.onForeground()
        assertEquals(2, fetches)
        assertFalse(UpdatePolicy.isRequired(10, c.state.value))
    }

    @Test
    fun aFailedDownloadTakesTheRestartOfferAway() = runTest {
        val c = checker(MemoryStore(), FakePlay())
        c.onDownloaded()
        assertTrue(c.state.value.downloaded)
        c.onDownloadEnded()
        assertFalse(c.state.value.downloaded)
    }
}
