package com.solutions5060.aria.wear.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchLanguageTest {
    @Test
    fun sameAsPhoneFollowsThePhonesTag() {
        assertEquals("de", WatchLanguage.resolve(WatchLanguageChoice.SameAsPhone, "de"))
    }

    @Test
    fun sameAsPhoneWithoutATagUsesTheWatchSystem() {
        assertNull(WatchLanguage.resolve(WatchLanguageChoice.SameAsPhone, null))
    }

    @Test
    fun watchSystemIgnoresThePhone() {
        assertNull(WatchLanguage.resolve(WatchLanguageChoice.WatchSystem, "de"))
    }

    @Test
    fun aSpecificLanguageWinsOverThePhone() {
        assertEquals("fr", WatchLanguage.resolve(WatchLanguageChoice.Specific("fr"), "de"))
    }

    @Test
    fun anUnsupportedPhoneTagUsesTheWatchSystem() {
        assertNull(WatchLanguage.resolve(WatchLanguageChoice.SameAsPhone, "pt"))
    }

    @Test
    fun aRegionalPhoneTagKeepsItsLanguage() {
        assertEquals("de", WatchLanguage.resolve(WatchLanguageChoice.SameAsPhone, "de-AT"))
    }

    @Test
    fun anUnsupportedSpecificTagUsesTheWatchSystem() {
        assertNull(WatchLanguage.resolve(WatchLanguageChoice.Specific("pt"), "de"))
    }
}
