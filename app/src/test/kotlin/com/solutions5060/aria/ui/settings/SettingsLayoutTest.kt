package com.solutions5060.aria.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsLayoutTest {

    private val signedIn = SettingsInputs(
        signedIn = true,
        hasError = true,
        watchShown = true,
        holdForMeAvailable = true,
        wallpaperColorsSupported = true,
        hasDeviceId = true,
        hasExtensionId = true,
        directoryAvailable = true,
    )

    private val signedOut = SettingsInputs(signedIn = false)

    private fun order(inputs: SettingsInputs) = SettingsLayout.groups(inputs).map { it.first }

    @Test
    fun menuStartsWithAccountAndCallingAndEndsWithAbout() {
        assertEquals(
            listOf(
                SettingsGroup.ACCOUNT,
                SettingsGroup.CALLING,
                SettingsGroup.RECORDING_TRANSCRIPTION,
                SettingsGroup.WATCH,
                SettingsGroup.SECURITY,
                SettingsGroup.APPEARANCE,
                SettingsGroup.ADVANCED,
                SettingsGroup.ABOUT,
            ),
            order(signedIn),
        )
    }

    @Test
    fun accountTransferIsSearchableOnlyForSupportedSignedInAccounts() {
        fun shown(inputs: SettingsInputs) =
            SettingsRow.ACCOUNT_TRANSFER in SettingsLayout.rows(SettingsGroup.ACCOUNT, inputs)
        assertTrue(shown(signedIn.copy(transferAvailable = true)))
        assertFalse(shown(signedIn))
        assertFalse(shown(signedOut.copy(transferAvailable = true)))
    }

    @Test
    fun noGroupIsEverShownWithoutRows() {
        // Every combination of the inputs.
        for (bits in 0 until (1 shl 10)) {
            fun b(i: Int) = bits and (1 shl i) != 0
            val inputs = SettingsInputs(b(0), b(1), b(2), b(3), b(4), b(5), b(6), b(7), b(8), b(9))
            val groups = SettingsLayout.groups(inputs)
            groups.forEach { (group, rows) -> assertTrue("$group empty for $inputs", rows.isNotEmpty()) }
            // A group left out is one with nothing to show.
            SettingsGroup.entries.filter { g -> groups.none { it.first == g } }.forEach { g ->
                assertTrue("$g hidden with rows for $inputs", SettingsLayout.rows(g, inputs).isEmpty())
            }
        }
    }

    @Test
    fun callingAccountsAreTogetherBeforePrimaryOnlySettings() {
        val rows = SettingsLayout.rows(SettingsGroup.ACCOUNT, signedIn.copy(hasError = false, multipleAccounts = true))
        assertEquals(listOf(SettingsRow.PROFILE, SettingsRow.CONNECT_OR_SCAN), rows.take(2))
        assertEquals(1, rows.count { it == SettingsRow.YOUR_PHOTO })
        assertEquals(SettingsRow.SIGN_OUT, rows.last())
    }

    @Test
    fun watchGroupShowsOutsideFixtureMode() {
        // Shown even signed out or with no watch: the row says so instead of hiding.
        assertTrue(SettingsGroup.WATCH in order(signedOut.copy(watchShown = true)))
        // Fixture mode never touches the Data Layer, so it has no Watch group.
        assertFalse(SettingsGroup.WATCH in order(signedIn.copy(watchShown = false)))
        assertEquals(listOf(SettingsRow.WATCH_STATUS, SettingsRow.WATCH_AUTO_SETUP), SettingsLayout.rows(SettingsGroup.WATCH, signedIn))
    }

    @Test
    fun signedOutShowsNoSignOutAndNoServerRows() {
        val groups = order(signedOut)
        assertFalse(SettingsRow.SIGN_OUT in SettingsLayout.rows(SettingsGroup.ACCOUNT, signedOut))
        assertFalse(SettingsRow.VIDEO_CALLS in SettingsLayout.rows(SettingsGroup.CALLING, signedOut))
        assertEquals(SettingsGroup.ABOUT, groups.last())
        assertEquals(
            listOf(SettingsRow.PROFILE, SettingsRow.CONNECT_OR_SCAN),
            SettingsLayout.rows(SettingsGroup.ACCOUNT, signedOut),
        )
        assertEquals(listOf(SettingsRow.CODECS, SettingsRow.DIAGNOSTICS), SettingsLayout.rows(SettingsGroup.ADVANCED, signedOut))
    }

    @Test
    fun rowsSitInTheirGroupsInOrder() {
        assertEquals(
            listOf(
                SettingsRow.VIDEO_CALLS,
                SettingsRow.DO_NOT_DISTURB,
                SettingsRow.FORWARDING,
                SettingsRow.CALL_HANDOFF,
                SettingsRow.HOLD_GREETING,
                SettingsRow.CALLER_VERIFICATION,
            ),
            SettingsLayout.rows(SettingsGroup.CALLING, signedIn),
        )
        assertEquals(
            listOf(SettingsRow.RECORDINGS, SettingsRow.ON_DEVICE_TRANSCRIPTION, SettingsRow.TRANSCRIPTS),
            SettingsLayout.rows(SettingsGroup.RECORDING_TRANSCRIPTION, signedIn),
        )
        assertEquals(
            listOf(
                SettingsRow.CODECS,
                SettingsRow.TRANSPORT,
                SettingsRow.DIAGNOSTICS,
                SettingsRow.DEVICE_ID,
                SettingsRow.EXTENSION_ID,
            ),
            SettingsLayout.rows(SettingsGroup.ADVANCED, signedIn),
        )
        assertFalse(SettingsRow.HOLD_GREETING in SettingsLayout.rows(SettingsGroup.CALLING, signedIn.copy(holdForMeAvailable = false)))
    }

    @Test
    fun everyRowAppearsExactlyOnce() {
        val all = SettingsGroup.entries.flatMap { SettingsLayout.rows(it, signedIn.copy(transferAvailable = true)) }
        assertEquals(SettingsRow.entries.toSet(), all.toSet())
        assertEquals(all.size, all.toSet().size)
    }

    @Test
    fun signOutEndsAccountAndPhotoNeedsADirectory() {
        val rows = SettingsLayout.rows(SettingsGroup.ACCOUNT, signedIn)
        assertEquals(SettingsRow.SIGN_OUT, rows.last())
        assertTrue(SettingsRow.YOUR_PHOTO in rows)
        assertFalse(SettingsRow.YOUR_PHOTO in SettingsLayout.rows(SettingsGroup.ACCOUNT, signedIn.copy(directoryAvailable = false)))
    }
}
