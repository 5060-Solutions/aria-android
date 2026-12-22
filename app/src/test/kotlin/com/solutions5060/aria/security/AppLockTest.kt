package com.solutions5060.aria.security

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {

    private class FakeSettings(override var enabled: Boolean = false, override var timeoutSeconds: Int = 60) : AppLockSettings

    private class FakeAuth(var availability: AppLockAvailability = AppLockAvailability.AVAILABLE, var result: Boolean = true) : UserAuthenticator {
        var prompts = 0
        override fun availability() = availability
        override suspend fun authenticate(reason: AppLockReason): Boolean { prompts++; return result }
    }

    private var now = 10_000L
    private val settings = FakeSettings()
    private val auth = FakeAuth()
    private fun lock() = AppLock(settings, auth) { now }

    @Test fun aServiceCannotShareALockedAccountBeforeTheNextForegroundEvent() = runBlocking {
        settings.enabled = true
        val lock = lock()
        assertFalse(lock.mayShareAccount())
        assertTrue(lock.unlock())
        assertTrue(lock.mayShareAccount())
        lock.onBackground()
        now += 59_999
        assertTrue(lock.mayShareAccount())
        now++
        assertFalse(lock.mayShareAccount())
        lock.onForeground()
        assertFalse(lock.mayShareAccount())
        assertTrue(lock.unlock())
        settings.timeoutSeconds = 0
        lock.onBackground()
        assertFalse(lock.mayShareAccount())
        settings.enabled = false
        assertTrue(lock.mayShareAccount())
    }

    @Test
    fun offByDefaultAndNothingIsEverCovered() {
        val l = lock()
        assertFalse(l.isLocked)
        assertFalse(l.covers("recordings"))
        l.onBackground(); now += 3_600_000; l.onForeground()
        assertFalse(l.isLocked)
    }

    @Test
    fun coldStartWithTheLockOnStartsLocked() {
        settings.enabled = true
        assertTrue(lock().isLocked)
    }

    @Test
    fun onlyTheSensitiveScreensAreCovered() {
        settings.enabled = true
        val l = lock()
        for (r in listOf("recordings", "transcripts", "voicemail", "messages", "messages/thread/{did}/{number}")) {
            assertTrue(r, l.covers(r))
        }
        // The dialer, call screens, history, contacts and settings stay reachable.
        for (r in listOf("dialer", "history", "contacts", "settings", "codecs", null)) {
            assertFalse(r.toString(), l.covers(r))
        }
    }

    @Test
    fun aSuccessfulPromptUnlocks() = runBlocking {
        settings.enabled = true
        val l = lock()
        assertTrue(l.unlock())
        assertFalse(l.isLocked)
        assertEquals(1, auth.prompts)
    }

    @Test
    fun aFailedOrCanceledPromptStaysLocked() = runBlocking {
        settings.enabled = true
        auth.result = false
        val l = lock()
        assertFalse(l.unlock())
        assertTrue(l.isLocked)
    }

    @Test
    fun relocksAfterTheTimeoutInTheBackgroundNotBefore() = runBlocking {
        settings.enabled = true
        settings.timeoutSeconds = 60
        val l = lock()
        l.unlock()
        l.onBackground(); now += 59_000; l.onForeground()
        assertFalse(l.isLocked)
        l.onBackground(); now += 60_000; l.onForeground()
        assertTrue(l.isLocked)
    }

    @Test
    fun zeroTimeoutLocksAtOnceOnLeaving() = runBlocking {
        settings.enabled = true
        settings.timeoutSeconds = 0
        val l = lock()
        l.unlock()
        l.onBackground(); l.onForeground()
        assertTrue(l.isLocked)
    }

    @Test
    fun idleInTheForegroundRelocks() = runBlocking {
        settings.enabled = true
        settings.timeoutSeconds = 60
        val l = lock()
        l.unlock()
        now += 59_000; l.tick()
        assertFalse(l.isLocked)
        l.onInteraction()
        now += 59_000; l.tick()
        assertFalse(l.isLocked)
        now += 2_000; l.tick()
        assertTrue(l.isLocked)
    }

    @Test
    fun anImmediateTimeoutStillAllowsAMinuteOfForegroundUse() = runBlocking {
        settings.enabled = true
        settings.timeoutSeconds = 0
        val l = lock()
        l.unlock()
        now += 30_000; l.tick()
        assertFalse(l.isLocked)
        now += 31_000; l.tick()
        assertTrue(l.isLocked)
    }

    @Test
    fun turningItOnNeedsAWorkingPromptAndLeavesTheAppUnlocked() = runBlocking {
        val l = lock()
        assertTrue(l.enable())
        assertTrue(settings.enabled)
        assertFalse(l.isLocked)
        assertEquals(1, auth.prompts)
    }

    @Test
    fun itCannotBeTurnedOnWithNothingToUnlockWith() = runBlocking {
        auth.availability = AppLockAvailability.NOT_SET_UP
        val l = lock()
        assertFalse(l.enable())
        assertFalse(settings.enabled)
        assertEquals(0, auth.prompts)
    }

    @Test
    fun aFailedPromptWhenTurningOnLeavesItOff() = runBlocking {
        auth.result = false
        assertFalse(lock().enable())
        assertFalse(settings.enabled)
    }

    @Test
    fun turningItOffAlsoNeedsThePrompt() = runBlocking {
        settings.enabled = true
        val l = lock()
        auth.result = false
        assertFalse(l.disable())
        assertTrue(settings.enabled)
        auth.result = true
        assertTrue(l.disable())
        assertFalse(settings.enabled)
        assertFalse(l.isLocked)
    }

    @Test
    fun whenTheOsCredentialIsRemovedTheLockStaysClosedUntilItIsBack() = runBlocking {
        settings.enabled = true
        val l = lock()
        auth.availability = AppLockAvailability.NOT_SET_UP
        // Fails closed: no way to unlock, and no silent bypass.
        assertFalse(l.unlock())
        assertTrue(l.isLocked)
        assertEquals(0, auth.prompts)
    }
}
