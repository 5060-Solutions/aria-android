package com.solutions5060.aria.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {

    private val day = UpdatePolicy.CHECK_INTERVAL_MS

    @Test
    fun parsesThePublishedFile() {
        val c = AppVersionConfig.parse(
            """{"ios":{"minimum":"1.1.0","latest":"1.1.2"},"android":{"minimumVersionCode":7,"latest":"1.1.1"}}""",
        )
        assertEquals(AppVersionConfig(7), c)
    }

    @Test
    fun parsesAnOptionalLocalizedMessageAndSkipsBlankEntries() {
        val c = AppVersionConfig.parse(
            """{"android":{"minimumVersionCode":9,"message":{"en":"Please update.","de":"Bitte aktualisieren.","fr":"  "}}}""",
        )
        assertEquals(mapOf("en" to "Please update.", "de" to "Bitte aktualisieren."), c?.message)
    }

    @Test
    fun aBrokenFileIsNoConfig() {
        assertNull(AppVersionConfig.parse("not json"))
        assertNull(AppVersionConfig.parse("""{"ios":{"minimum":"1.1.0"}}"""))
        assertNull(AppVersionConfig.parse("""{"android":{"minimumVersionCode":"seven"}}"""))
        assertNull(AppVersionConfig.parse("""{"android":{"minimumVersionCode":-1}}"""))
    }

    @Test
    fun checksAtMostOnceADay() {
        assertTrue(UpdatePolicy.isDue(null, 1_000))
        assertFalse(UpdatePolicy.isDue(1_000, 1_000 + day - 1))
        assertTrue(UpdatePolicy.isDue(1_000, 1_000 + day))
    }

    @Test
    fun aClockSetBackDoesNotStopChecks() {
        assertTrue(UpdatePolicy.isDue(10 * day, day))
    }

    @Test
    fun requiredOnlyBelowAKnownMinimum() {
        assertFalse(UpdatePolicy.isRequired(5, UpdateState()))
        assertTrue(UpdatePolicy.isRequired(6, UpdateState(minimumVersionCode = 7)))
        assertFalse(UpdatePolicy.isRequired(7, UpdateState(minimumVersionCode = 7)))
        assertFalse(UpdatePolicy.isRequired(12, UpdateState(minimumVersionCode = 7)))
    }

    @Test
    fun theRequiredScreenNeverShowsDuringACall() {
        val old = UpdateState(minimumVersionCode = 7)
        assertTrue(UpdatePolicy.showRequiredScreen(6, old, callActive = false))
        assertFalse(UpdatePolicy.showRequiredScreen(6, old, callActive = true))
    }

    @Test
    fun installingWaitsForTheCallToEnd() {
        assertTrue(UpdatePolicy.canRestartNow(callActive = false))
        assertFalse(UpdatePolicy.canRestartNow(callActive = true))
    }

    @Test
    fun theBannerShowsForANewerUndismissedVersion() {
        assertTrue(UpdatePolicy.showBanner(10, UpdateState(availableVersionCode = 11)))
        assertFalse(UpdatePolicy.showBanner(10, UpdateState()))
        assertFalse(UpdatePolicy.showBanner(11, UpdateState(availableVersionCode = 11)))
    }

    @Test
    fun aDismissalLastsUntilANewerVersion() {
        assertFalse(UpdatePolicy.showBanner(10, UpdateState(availableVersionCode = 11, dismissedVersionCode = 11)))
        assertTrue(UpdatePolicy.showBanner(10, UpdateState(availableVersionCode = 12, dismissedVersionCode = 11)))
    }

    @Test
    fun noBannerOnceDownloadedOrWhenRequired() {
        assertFalse(UpdatePolicy.showBanner(10, UpdateState(availableVersionCode = 11, downloaded = true)))
        assertFalse(UpdatePolicy.showBanner(10, UpdateState(availableVersionCode = 11, minimumVersionCode = 11)))
    }

    @Test
    fun theMessageFollowsTheLanguageWithEnglishAsFallback() {
        val m = mapOf("en" to "Update.", "de" to "Aktualisieren.")
        assertEquals("Aktualisieren.", UpdatePolicy.localizedMessage(m, "de"))
        assertEquals("Aktualisieren.", UpdatePolicy.localizedMessage(m, "de-AT"))
        assertEquals("Update.", UpdatePolicy.localizedMessage(m, "es"))
        assertNull(UpdatePolicy.localizedMessage(emptyMap(), "es"))
    }
}
