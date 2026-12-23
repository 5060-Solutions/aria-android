package com.solutions5060.aria

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intended
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.intent.matcher.IntentMatchers.hasData
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.call.UnencryptedCallNotices
import com.solutions5060.aria.fixtures.Fixtures
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.pbx.SelfServiceState
import com.solutions5060.aria.provisioning.DeepLinks
import com.solutions5060.aria.ui.call.CallScreenTags
import com.solutions5060.aria.ui.call.CallStatsModel
import com.solutions5060.aria.ui.call.CallStatsTags
import com.solutions5060.aria.ui.call.StatsHint
import com.solutions5060.aria.ui.call.StatsRow
import com.solutions5060.aria.ui.call.KeypadTags
import com.solutions5060.aria.ui.forwarding.ForwardingTags
import com.solutions5060.aria.ui.settings.CallingSectionTags
import com.solutions5060.aria.ui.settings.CodecsTags
import com.solutions5060.aria.ui.settings.SettingsGroup
import com.solutions5060.aria.ui.settings.SettingsTags
import com.solutions5060.aria.ui.setup.ManualSetupTags
import org.hamcrest.Matchers.allOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.solutions5060.aria.fixtures.FakeHoldApi
import com.solutions5060.aria.hold.HoldGreeting
import com.solutions5060.aria.ui.call.HoldTags
import com.solutions5060.aria.video.VideoOptions
import java.util.regex.Pattern
import uniffi.aria_mobile.AudioCodec

/**
 * End-to-end UI checks on the real activity in debug fixture mode (sample
 * data, no network, no engine). Run on the aria_pixel_b AVD:
 * `ANDROID_SERIAL=emulator-5556 ./gradlew :app:connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class AriaUiTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device: UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun str(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    @Before
    fun reset() {
        SelfServiceState.clear()
        // Each test's fixture call is new: its one-time unencrypted notice may show again.
        UnencryptedCallNotices.shared.retainOnly(emptySet())
        DeepLinks.pending.value?.let(DeepLinks::consume)
    }

    @After
    fun tearDown() {
        scenario?.close()
        Fixtures.clear()
    }

    /** Launches a fixture scene and checks that no runtime permission dialog came up with it. */
    private fun launch(
        scene: String, tab: String? = null, noHoldForMe: Boolean = false,
        lines: Boolean = false, transfer: Boolean = false,
    ) {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(Fixtures.EXTRA_SCENE, scene)
            .putExtra(Fixtures.EXTRA_LINES, lines)
            .putExtra(Fixtures.EXTRA_TRANSFER, transfer)
            .putExtra(Fixtures.EXTRA_NO_HOLD_FOR_ME, noHoldForMe)
        tab?.let { intent.putExtra(Fixtures.EXTRA_TAB, it) }
        scenario = ActivityScenario.launch(intent)
        compose.waitForIdle()
        assertNoPermissionDialog()
    }

    /** No system permission prompt (contacts, microphone, camera, notifications) is on screen. */
    private fun assertNoPermissionDialog() {
        device.waitForIdle()
        val dialog = device.findObject(By.pkg(Pattern.compile(".*permissioncontroller.*")))
        assertNull("A runtime permission dialog appeared at launch", dialog)
    }

    private fun tab(@StringRes label: Int) = compose.onNode(hasText(str(label)) and hasClickAction())

    // ── Onboarding and manual login ────────────────────────────────────

    @Test
    fun manualLoginValidatesEveryField() {
        launch("onboarding")
        // Onboarding: hero, then the setup method, then the permission primer.
        compose.onNodeWithText(str(R.string.ui_onboarding_get_started)).performClick()
        compose.onNodeWithText(str(R.string.ui_onboarding_manual)).performClick()
        compose.onNodeWithText(str(R.string.ui_onboarding_continue)).performClick()

        compose.onNodeWithTag(ManualSetupTags.SIGN_IN).performClick()
        compose.onNodeWithText(str(R.string.manual_setup_error_server_required)).assertExists()
        compose.onNodeWithText(str(R.string.manual_setup_error_extension_required)).assertExists()
        compose.onNodeWithText(str(R.string.manual_setup_error_password_required)).assertExists()

        compose.onNodeWithTag(ManualSetupTags.SERVER).performTextInput("not a host")
        compose.onNodeWithTag(ManualSetupTags.EXTENSION).performTextInput("101")
        compose.onNodeWithTag(ManualSetupTags.PASSWORD).performTextInput("secret")
        compose.onNodeWithTag(ManualSetupTags.API_URL).performTextInput("http://api.example.com")
        compose.onNodeWithTag(ManualSetupTags.SIGN_IN).performScrollTo().performClick()
        compose.onNodeWithText(str(R.string.manual_setup_error_server_invalid)).assertExists()
        // HTTPS only: a cleartext API URL is refused, never upgraded or used.
        compose.onNodeWithText(str(R.string.manual_setup_error_api_not_https)).assertExists()
        compose.onNodeWithText(str(R.string.manual_setup_error_extension_required)).assertDoesNotExist()
    }

    // ── Tabs ──────────────────────────────────────────────────────────

    @Test
    fun everyTabOpens() {
        launch("main")
        for (label in listOf(
            R.string.ui_tab_history,
            R.string.ui_tab_contacts,
            R.string.ui_tab_voicemail,
            R.string.ui_tab_settings,
            R.string.ui_tab_dialer,
        )) {
            tab(label).performClick()
            compose.waitForIdle()
            tab(label).assertIsSelected()
            assertNoPermissionDialog()
        }
        tab(R.string.ui_tab_settings).performClick()
        compose.onNodeWithTag(SettingsTags.SEARCH).assertIsDisplayed()
        compose.onNodeWithTag(SettingsTags.group(SettingsGroup.CALLING)).assertIsDisplayed()
        compose.onNodeWithTag(CallingSectionTags.DND).assertDoesNotExist()
    }

    // ── Dialer and emergency hand-off ────────────────────────────────

    /** A dial key: TalkBack reads "5, J K L", or just "1". */
    private fun key(digit: String) = compose.onNode(
        SemanticsMatcher("dial key $digit") { node ->
            val cd = node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { null }?.firstOrNull()
            cd == digit || cd?.startsWith("$digit,") == true
        } and hasClickAction(),
    )

    @Test
    fun dialerTakesDigitsAndBackspace() {
        launch("main", tab = "dialer")
        key("5").performClick()
        key("5").performClick()
        key("1").performClick()
        compose.onNode(hasContentDescription("${str(R.string.ui_dialer_number)}, 5 5 1")).assertExists()
        compose.onNodeWithContentDescription(str(R.string.ui_dialer_delete)).performClick()
        compose.onNode(hasContentDescription("${str(R.string.ui_dialer_number)}, 5 5")).assertExists()
    }

    @Test
    fun videoIsOptInAndEmergencyNumbersNeverShowIt() {
        val saved = VideoOptions.enabled(context)
        try {
            VideoOptions.setEnabled(context, false)
            launch("main", tab = "dialer")
            key("1").performClick()
            compose.onNodeWithContentDescription(str(R.string.video_call)).assertDoesNotExist()
            VideoOptions.setEnabled(context, true)
            key("2").performClick()
            compose.onNodeWithContentDescription(str(R.string.video_call)).assertIsDisplayed()
            compose.onNodeWithContentDescription(str(R.string.ui_dialer_call)).assertIsDisplayed()
            repeat(2) { compose.onNodeWithContentDescription(str(R.string.ui_dialer_delete)).performClick() }
            key("9").performClick()
            repeat(2) { key("1").performClick() }
            compose.onNodeWithContentDescription(str(R.string.video_call)).assertDoesNotExist()
            assertNoPermissionDialog()
        } finally {
            VideoOptions.setEnabled(context, saved)
        }
    }

    @Test
    fun compatibleIncomingCallKeepsItsAudioActionAndNeverStartsTheCamera() {
        launch("incoming")
        compose.onNodeWithText(str(R.string.video_answer)).assertDoesNotExist()
        val ringing = CallManager.calls.value.single()
        compose.runOnIdle { CallManager.showFixtureCalls(listOf(ringing.copy(videoOffered = true))) }
        compose.onNodeWithContentDescription(str(R.string.video_audio)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.video_answer)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.video_preview)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.video_share)).assertDoesNotExist()
        assertNoPermissionDialog()
    }

    @Test
    fun anEmergencyNumberGoesToTheSystemDialerAndNeverOverVoip() {
        Intents.init()
        try {
            // Answer the hand-off ourselves so no real dialer opens on the AVD.
            intending(hasAction(Intent.ACTION_DIAL)).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, null))
            launch("main", tab = "dialer")
            key("9").performClick()
            key("1").performClick()
            key("1").performClick()
            compose.onNodeWithContentDescription(str(R.string.ui_dialer_call)).performClick()
            compose.waitForIdle()

            intended(allOf(hasAction(Intent.ACTION_DIAL), hasData(Uri.parse("tel:911"))))
            // No VoIP call was started: no call record, nothing on the call screen.
            assertTrue(CallManager.calls.value.isEmpty())
            assertNull(CallManager.state.value)
        } finally {
            Intents.release()
        }
    }

    // ── Settings order ────────────────────────────────────────────────

    @Test
    fun onlyAddingAnAccountIsOfferedForOneLine() {
        launch("main")
        compose.onNodeWithTag("outgoing_line_dialer").assertDoesNotExist()
        tab(R.string.ui_tab_settings).performClick()
        openSettingsPage(SettingsGroup.ACCOUNT)
        compose.onNodeWithTag("outgoing_line_settings").assertDoesNotExist()
        compose.onNodeWithTag("add_calling_account").performScrollTo().performClick()
        compose.onNodeWithText(str(R.string.ui_settings_scan_qr)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ui_onboarding_open_link)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ui_onboarding_manual)).performClick()
        compose.onNodeWithTag(ManualSetupTags.SERVER).assertIsDisplayed()
    }

    @Test
    fun chooseFromTheDialerThenRemoveThatLineInSettings() {
        launch("main", lines = true, transfer = true)
        val other = Fixtures.phoneLines.value.lines.last()
        compose.onNodeWithTag("outgoing_line_dialer").assertIsDisplayed().performClick()
        compose.onNodeWithText(str(R.string.line_explainer)).assertIsDisplayed()
        compose.onNodeWithTag("outgoing_line_" + other.id).performClick()
        compose.onNodeWithText(str(R.string.line_from, other.number)).assertIsDisplayed()
        compose.waitForIdle()
        captureFixture("outgoing-support")
        compose.onNodeWithTag("outgoing_line_dialer").performClick()
        compose.onNodeWithTag("outgoing_line_" + other.id).assertIsSelected()
        compose.waitForIdle()
        captureFixture("choose-outgoing")
        device.pressBack()
        compose.waitForIdle()
        tab(R.string.ui_tab_settings).performClick()
        openSettingsPage(SettingsGroup.ACCOUNT)
        compose.onNodeWithTag("outgoing_line_settings").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("automatic_account_transfer").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(str(R.string.transfer_cloud)).assertIsDisplayed()
        compose.waitForIdle()
        captureFixture("multiple-accounts")
        compose.onNodeWithTag("remove_line_" + other.id).performScrollTo().performClick()
        compose.onNodeWithText(str(R.string.line_remove_body, other.address)).assertIsDisplayed()
        compose.onNode(hasText(str(R.string.line_remove)) and hasClickAction()).performClick()
        compose.onNodeWithTag("outgoing_line_settings").assertDoesNotExist()
        compose.onNodeWithTag("add_calling_account").assertExists()
        assertNull(Fixtures.phoneLines.value.outboundId)
    }

    @Test
    fun incomingCallIdentifiesTheReceivingLineEvenIfItIsNotSelected() {
        launch("incoming", lines = true)
        val other = Fixtures.phoneLines.value.lines.last()
        compose.onNodeWithText(str(R.string.line_incoming, other.name)).assertIsDisplayed()
        compose.onNodeWithText("1002").assertIsDisplayed()
        compose.onNodeWithText("@", substring = true).assertDoesNotExist()
        assertNull(Fixtures.phoneLines.value.outboundId)
        compose.waitForIdle()
        captureFixture("incoming-on-support")
    }

    @Test
    fun publicCallbackShowsTheExtensionAndOutgoingLineWithoutDomains() {
        launch("in-call", lines = true)
        compose.onNodeWithText(str(R.string.line_from, "Support · 2085")).assertIsDisplayed()
        compose.onNodeWithText("204").assertIsDisplayed()
        for (address in listOf("@", "office.example", "support.example.com", "sips:")) {
            compose.onNodeWithText(address, substring = true).assertDoesNotExist()
        }
        assertNull(Fixtures.phoneLines.value.outboundId)
        compose.waitForIdle()
        captureFixture("support-callback")
    }

    @Test
    fun restoreOnANewPhoneIsSearchableUnderAccount() {
        launch("main", tab = "settings", transfer = true)
        val search = compose.onNodeWithTag(SettingsTags.SEARCH)
        search.performTextInput(str(R.string.transfer_title))
        compose.onNodeWithTag(SettingsTags.group(SettingsGroup.ACCOUNT)).assertIsDisplayed()
        search.performImeAction()
        compose.onNodeWithTag("automatic_account_transfer").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(str(R.string.transfer_cloud)).assertIsDisplayed()
        compose.waitForIdle()
        captureFixture("restore-on-a-new-phone")
    }

    private fun openSettingsPage(group: SettingsGroup) {
        compose.onNodeWithTag(SettingsTags.group(group)).performScrollTo().performClick()
        compose.onNodeWithTag(SettingsTags.page(group)).assertExists()
    }

    private fun backToSettingsMenu() {
        // Compose can switch pages without a window change event. Wait for
        // the menu itself, then let each test check the restored state.
        device.pressBack()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(SettingsTags.SEARCH).fetchSemanticsNodes().size == 1
        }
    }

    @Test
    fun settingsSearchOpensCodecsAndBackKeepsTheQuery() {
        launch("main", tab = "settings")
        val search = compose.onNodeWithTag(SettingsTags.SEARCH)
        search.performTextInput("Opus")
        compose.onNodeWithTag(SettingsTags.group(SettingsGroup.ACCOUNT)).assertDoesNotExist()
        compose.onNodeWithTag(SettingsTags.group(SettingsGroup.ADVANCED)).assertIsDisplayed()
        search.performImeAction()
        compose.onNodeWithTag(CodecsTags.row(AudioCodec.OPUS)).assertIsDisplayed()
        backToSettingsMenu()
        search.assert(hasText("Opus"))
        compose.onNodeWithTag(SettingsTags.group(SettingsGroup.ACCOUNT)).assertDoesNotExist()
        compose.onNodeWithContentDescription(str(R.string.ui_contacts_clear_search)).performClick()
        compose.onNodeWithTag(SettingsTags.group(SettingsGroup.ACCOUNT)).assertIsDisplayed()
    }

    @Test
    fun settingsSearchDoesNotExposeAnUnavailableWatchOrChangeDnd() {
        launch("main", tab = "settings")
        val search = compose.onNodeWithTag(SettingsTags.SEARCH)
        search.performTextInput("Wear OS")
        compose.onNodeWithText(str(R.string.settings_no_match)).assertIsDisplayed()
        compose.onNodeWithContentDescription(str(R.string.ui_contacts_clear_search)).performClick()
        search.performTextInput("DND")
        search.performImeAction()
        compose.onNodeWithTag(CallingSectionTags.DND).assertIsDisplayed()
        compose.waitUntil(5_000) { SelfServiceState.state.value.doNotDisturb != null }
        assertEquals(false, SelfServiceState.state.value.doNotDisturb)
        backToSettingsMenu()
        search.assert(hasText("DND"))
    }

    @Test
    fun settingsGroupsRunTopToBottomInOrder() {
        launch("main", tab = "settings")
        // The fixture has no watch: its group is left out, header and all.
        compose.onNodeWithTag(SettingsTags.group(SettingsGroup.WATCH)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.ui_settings_watch)).assertDoesNotExist()
        val expected = SettingsGroup.entries - SettingsGroup.WATCH
        // positionInRoot is unclipped, so groups below the fold still have a real top.
        val tops = expected.map { group ->
            compose.onNodeWithTag(SettingsTags.group(group)).fetchSemanticsNode().positionInRoot.y
        }
        assertEquals(tops.sorted(), tops)
        // Only the selected page is mounted. Sign out stays inside Account.
        compose.onNodeWithText(str(R.string.ui_settings_sign_out)).assertDoesNotExist()
        openSettingsPage(SettingsGroup.ADVANCED)
        compose.onNode(
            hasTestTag(CallingSectionTags.CODECS) and
                hasAnyAncestor(hasTestTag(SettingsTags.page(SettingsGroup.ADVANCED))),
        ).assertExists()
        backToSettingsMenu()
        openSettingsPage(SettingsGroup.ACCOUNT)
        compose.onNodeWithText(str(R.string.ui_settings_sign_out)).performScrollTo().assertIsDisplayed()
    }

    // ── Do Not Disturb and forwarding ─────────────────────────────────

    @Test
    fun dndToggleAndForwardingSave() {
        launch("main", tab = "settings")
        openSettingsPage(SettingsGroup.CALLING)
        compose.onNodeWithTag(CallingSectionTags.DND).performScrollTo()
        compose.waitUntil(5_000) { SelfServiceState.state.value.doNotDisturb != null }
        // The whole row is the switch (one toggleable node inside the tagged row).
        val dnd = compose.onNode(isToggleable() and hasAnyAncestor(hasTestTag(CallingSectionTags.DND)))
        dnd.assertIsOff()
        dnd.performClick()
        compose.waitUntil(5_000) { SelfServiceState.state.value.doNotDisturb == true }
        dnd.assertIsOn()

        compose.onNodeWithTag(CallingSectionTags.FORWARDING).performScrollTo().performClick()
        val type = ForwardType.UNCONDITIONAL
        compose.onNodeWithTag(ForwardingTags.destination(type)).performTextInput("2001")
        compose.onNodeWithTag(ForwardingTags.save(type)).performClick()
        compose.waitUntil(5_000) { SelfServiceState.state.value.forward(type)?.destination == "2001" }
        compose.onNodeWithTag(ForwardingTags.enabled(type)).assertIsOn()
        assertTrue(SelfServiceState.state.value.forwardingOn)
    }

    // ── Merge and split on the two-call fixture ──────────────────────

    @Test
    fun mergeThenSplitTheTwoCalls() {
        launch("two-calls")
        assertEquals(2, CallManager.calls.value.size)

        // The other-call row offers Merge next to Swap and End.
        compose.onNode(hasContentDescription(str(R.string.ui_call_merge)) and hasClickAction()).performClick()
        compose.waitUntil(5_000) { CallManager.calls.value.all { it.inConference } }

        // Split lives in the overflow menu while conferenced.
        compose.onNodeWithContentDescription(str(R.string.ui_call_more)).performClick()
        compose.onNode(hasText(str(R.string.ui_call_split)) and hasClickAction()).performClick()
        compose.waitUntil(5_000) { CallManager.calls.value.none { it.inConference } }
        val (older, newer) = CallManager.calls.value
        assertTrue(older.onHold)
        assertTrue(!newer.onHold)
    }

    // ── In-call layout ───────────────────────────────────────────────

    @Test
    fun theControlsAreSixInThePhoneAppsOrderAndTransferIsInTheOverflow() {
        launch("in-call")
        val labels = listOf(R.string.ui_call_mute, R.string.ui_call_keypad, R.string.ui_call_speaker, R.string.ui_call_hold, R.string.ui_call_add_call, R.string.move_button)
        val bounds = labels.map { compose.onNodeWithContentDescription(str(it)).fetchSemanticsNode().boundsInRoot }
        // Two rows of three: the first three share a top, the last three share a lower one, left to right.
        assertEquals(bounds[0].top, bounds[1].top, 1f)
        assertEquals(bounds[1].top, bounds[2].top, 1f)
        assertEquals(bounds[3].top, bounds[4].top, 1f)
        assertTrue(bounds[3].top > bounds[0].top)
        assertTrue(bounds[0].left < bounds[1].left && bounds[1].left < bounds[2].left)
        assertTrue(bounds[3].left < bounds[4].left && bounds[4].left < bounds[5].left)
        // Equal cells.
        assertTrue(bounds.all { Math.abs(it.width - bounds[0].width) < 1f })
        compose.onAllNodesWithContentDescription(str(R.string.ui_call_transfer)).assertCountEquals(0)
        compose.onNodeWithContentDescription(str(R.string.ui_call_more)).performClick()
        compose.onNode(hasText(str(R.string.ui_call_transfer)) and hasClickAction()).assertExists()
    }

    @Test
    fun endCallIsFullyVisibleBeforeAndAfterOpeningTheKeypad() {
        launch("in-call")
        fun endBounds(): androidx.compose.ui.geometry.Rect {
            val end = compose.onNodeWithContentDescription(str(R.string.ui_call_hang_up))
                .assertIsDisplayed().fetchSemanticsNode()
            val visible = end.boundsInRoot
            // A sliver of a clipped action also passes assertIsDisplayed().
            assertEquals(end.size.height.toFloat(), visible.height, 1f)
            assertEquals(end.size.width.toFloat(), visible.width, 1f)
            assertTrue(visible.height >= with(compose.density) { 72.dp.toPx() } - 1)
            return visible
        }
        val initial = endBounds()
        compose.onNodeWithContentDescription(str(R.string.ui_call_keypad)).performClick()
        compose.onNodeWithTag(KeypadTags.HIDE).assertIsDisplayed()
        val withKeys = endBounds()
        val pound = compose.onNodeWithContentDescription(str(R.string.ui_dial_pound)).assertIsDisplayed().fetchSemanticsNode()
        assertEquals(pound.size.height.toFloat(), pound.boundsInRoot.height, 1f)
        assertEquals(initial.bottom, withKeys.bottom, 1f)
        assertEquals(initial.center.x, withKeys.center.x, 1f)
    }

    @Test
    fun twoCallLayoutKeepsEndCallAndTransferReachable() {
        launch("two-calls")
        val end = compose.onNodeWithContentDescription(str(R.string.ui_call_hang_up))
            .assertIsDisplayed().fetchSemanticsNode()
        assertEquals(end.size.height.toFloat(), end.boundsInRoot.height, 1f)
        val transfer = compose.onNode(hasText(str(R.string.ui_call_complete_transfer)) and hasClickAction())
            .performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        assertEquals(transfer.size.height.toFloat(), transfer.boundsInRoot.height, 1f)
        assertTrue(!end.boundsInRoot.overlaps(transfer.boundsInRoot))
    }

    @Test
    fun theKeypadReplacesTheGridInPlaceAndHideBringsItBack() {
        launch("in-call")
        compose.onNodeWithContentDescription(str(R.string.ui_call_keypad)).performClick()
        compose.onNodeWithTag(KeypadTags.PANEL).assertExists()
        compose.onAllNodesWithContentDescription(str(R.string.ui_call_mute)).assertCountEquals(0)
        compose.onNodeWithText(str(R.string.ui_call_hide_keypad)).assertExists()
        compose.onNodeWithContentDescription("5, J K L").performClick()
        compose.onNodeWithContentDescription("5, J K L").performClick()
        // The digits are one TalkBack node ("Digits sent 55"); its text has no node of its own.
        compose.onNodeWithTag(KeypadTags.SENT)
            .assertContentDescriptionEquals("${str(R.string.ui_call_keypad_sent)} 55")
        compose.onNodeWithTag(KeypadTags.HIDE).performClick()
        compose.onNodeWithTag(KeypadTags.PANEL).assertDoesNotExist()
        compose.onNodeWithContentDescription(str(R.string.ui_call_mute)).assertExists()
    }

    // ── Call encryption callout ──────────────────────────────────────

    private fun noticeShowing(): Boolean =
        compose.onAllNodesWithText(str(R.string.ui_call_unencrypted_notice)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun anUnencryptedCallIsCalledOut() {
        launch("in-call-unencrypted")
        // The amber capsule, read as "Call not encrypted", never the encrypted one.
        compose.onNodeWithTag(CallScreenTags.NOT_ENCRYPTED)
            .assertIsDisplayed()
            .assertContentDescriptionContains(str(R.string.ui_call_not_encrypted_description), substring = true)
        compose.onAllNodesWithTag(CallScreenTags.ENCRYPTED).assertCountEquals(0)

        // The one-time notice comes up by itself.
        compose.waitUntil(5_000) { noticeShowing() }

        // Dismissed, it does not come back on its own.
        compose.onNode(hasContentDescription("Dismiss") and hasClickAction()).performClick()
        compose.waitUntil(5_000) { !noticeShowing() }
        Thread.sleep(2_000)
        compose.waitForIdle()
        assertTrue("the notice is once per call", !noticeShowing())

        // Tapping the capsule explains it again.
        compose.onNodeWithTag(CallScreenTags.NOT_ENCRYPTED).performClick()
        compose.waitUntil(5_000) { noticeShowing() }
    }

    @Test
    fun anEncryptedCallShowsNoWarning() {
        launch("in-call")
        compose.onNodeWithTag(CallScreenTags.ENCRYPTED)
            .assertIsDisplayed()
            .assertContentDescriptionContains(str(R.string.ui_call_encrypted), substring = true)
        compose.onAllNodesWithTag(CallScreenTags.NOT_ENCRYPTED).assertCountEquals(0)
        compose.waitForIdle()
        assertTrue("no notice for an encrypted call", !noticeShowing())
    }

    // ── Live call stats ──────────────────────────────────────────────

    private fun statsRow(row: StatsRow) = compose.onNodeWithTag(CallStatsTags.row(row))

    @Test
    fun theQualityBarsOpenLiveStatsAndCopyThem() {
        launch("in-call")
        compose.onNodeWithTag(CallScreenTags.QUALITY)
            .assertIsDisplayed()
            .assertContentDescriptionContains(str(R.string.ui_call_quality, str(R.string.ui_call_quality_good)))
            .assert(hasClickAction())
            .performClick()
        compose.onNodeWithText(str(R.string.call_stats_title)).assertIsDisplayed()
        // Every row, in plain words; what the phone cannot measure says so.
        StatsRow.entries.forEach { statsRow(it).performScrollTo().assertIsDisplayed() }
        statsRow(StatsRow.QUALITY).assert(hasText(str(R.string.ui_call_quality_good), substring = true))
        statsRow(StatsRow.ENCRYPTED).assert(hasText(str(R.string.call_stats_yes)))
        statsRow(StatsRow.LOSS_OUT).assert(hasText(str(R.string.call_stats_not_measured)))
        statsRow(StatsRow.ROUND_TRIP).assert(hasText(str(R.string.call_stats_not_measured)))
        statsRow(StatsRow.MEDIA_SERVER).assert(hasText("203.0.113.24:31204"))
        statsRow(StatsRow.LAST_PACKET).assert(hasText(str(R.string.call_stats_ms_ago, "18")))
        statsRow(StatsRow.DEVICE_LOAD).assert(
            hasText(str(R.string.call_stats_device_load_value, str(R.string.call_stats_device_normal), "0", CallStatsModel.cpu(6.5))),
        )
        StatsHint.entries.forEach { compose.onNodeWithTag(CallStatsTags.hint(it)).assertDoesNotExist() }

        // Pinned below the scrolling rows.
        compose.onNodeWithTag(CallStatsTags.COPY).assertIsDisplayed().performClick()
        compose.onNodeWithText(str(R.string.call_stats_copied)).assertExists()
        var clip: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.text?.toString()
        }
        val copied = clip.orEmpty()
        assertTrue(copied, copied.startsWith("Aria call stats"))
        assertTrue(copied, copied.contains("Media server: 203.0.113.24:31204"))
        assertTrue(copied, copied.contains("Round trip: not measured"))
        assertTrue(copied, copied.contains("Device load: normal; late sends 0; app CPU 6.5% of one core"))
        assertTrue(copied, copied.contains("Battery Saver: off"))
    }

    @Test
    fun aPoorCallExplainsWhatIsWrong() {
        launch("in-call-poor-audio")
        compose.onNodeWithTag(CallScreenTags.QUALITY)
            .assertContentDescriptionContains(str(R.string.ui_call_quality, str(R.string.ui_call_quality_poor)))
        // The scene opens the sheet on its warnings.
        listOf(StatsHint.HIGH_LOSS, StatsHint.UNSTEADY, StatsHint.SLOW_SEND, StatsHint.MIC_GAPS, StatsHint.HEAVY_LOAD).forEach {
            compose.onNodeWithTag(CallStatsTags.hint(it)).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText(str(R.string.call_stats_hint_high_loss)).assertExists()
        compose.onNodeWithText(str(R.string.call_stats_hint_heavy_load)).assertExists()
        statsRow(StatsRow.DEVICE_LOAD).performScrollTo()
            .assert(hasText(str(R.string.call_stats_device_load_value, str(R.string.call_stats_device_busy), "214", CallStatsModel.cpu(87.0))))
        // The phone's own conditions are hints only: the fixture phone is cool, with Battery Saver off.
        compose.onNodeWithTag(CallStatsTags.hint(StatsHint.DEVICE_HOT)).assertDoesNotExist()
        compose.onNodeWithTag(CallStatsTags.hint(StatsHint.BATTERY_SAVER)).assertDoesNotExist()
        compose.onNodeWithTag(CallStatsTags.hint(StatsHint.NOT_ENCRYPTED)).assertDoesNotExist()
        compose.onNodeWithTag(CallStatsTags.hint(StatsHint.NO_AUDIO)).assertDoesNotExist()
    }

    @Test
    fun anUnencryptedCallsQualityBarsStillOpenTheStats() {
        launch("in-call-unencrypted")
        compose.onNodeWithTag(CallScreenTags.QUALITY).performClick()
        compose.onNodeWithTag(CallStatsTags.hint(StatsHint.NOT_ENCRYPTED)).performScrollTo().assertIsDisplayed()
        statsRow(StatsRow.ENCRYPTED).assert(hasText(str(R.string.call_stats_no)))
    }

    // ── Hold for me ──────────────────────────────────────────────────

    @Test
    fun holdForMeIsInTheOverflowAndStartsWithTheChosenGreeting() {
        launch("in-call-hold-for-me")
        compose.onNodeWithContentDescription(str(R.string.ui_call_more)).performClick()
        compose.onNodeWithTag(HoldTags.OVERFLOW).performClick()
        compose.onNodeWithTag(HoldTags.greeting(HoldGreeting.ASSISTANT)).performClick()
        compose.onNodeWithTag(HoldTags.START).performClick()
        compose.waitUntil(5_000) { FakeHoldApi.calls.isNotEmpty() }
        assertEquals(listOf("start:assistant"), FakeHoldApi.calls)
    }

    @Test
    fun aRefusedHoldForMeClosesTheSheetAndShowsItsReason() {
        launch("in-call-hold-for-me")
        FakeHoldApi.refuseNextStart = 409 to """{"error":"refused","reason":"emergency"}"""
        compose.onNodeWithContentDescription(str(R.string.ui_call_more)).performClick()
        compose.onNodeWithTag(HoldTags.OVERFLOW).performClick()
        compose.onNodeWithTag(HoldTags.START).performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(str(R.string.ui_hold_error_emergency)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(HoldTags.START).assertDoesNotExist()
        assertEquals(emptyList<String>(), FakeHoldApi.calls)
    }

    @Test
    fun theyreBackShowsTheTranscriptAndStillOnHold() {
        launch("incoming-hold-return")
        compose.onNodeWithText(str(R.string.ui_hold_theyre_back, "Acme Bank")).assertIsDisplayed()
        compose.onNodeWithTag(HoldTags.TRANSCRIPT).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ui_hold_transcript_title)).assertIsDisplayed()
        compose.onNodeWithText("Hi, this is Dana from Acme.").assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ui_hold_speaker_caller)).assertIsDisplayed()
        // The fixed Decline and Answer stay, with Still on hold above them.
        compose.onNodeWithContentDescription(str(R.string.ui_call_decline)).assertIsDisplayed()
        compose.onNodeWithContentDescription(str(R.string.ui_call_answer)).assertIsDisplayed()
        compose.onNodeWithTag(HoldTags.STILL_ON_HOLD).assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { FakeHoldApi.calls.isNotEmpty() }
        assertEquals(listOf("still"), FakeHoldApi.calls)
    }

    @Test
    fun holdForMeIsHiddenWithoutTheFlag() {
        launch("in-call-hold-for-me", noHoldForMe = true)
        compose.onNodeWithContentDescription(str(R.string.ui_call_more)).performClick()
        compose.onNodeWithText(str(R.string.ui_call_record)).assertExists()
        compose.onNodeWithTag(HoldTags.OVERFLOW).assertDoesNotExist()
    }

    @Test
    fun theWaitingCardShowsElapsedAndCancelOffersRejoinOrHangUp() {
        launch("hold-waiting")
        compose.onNodeWithTag(HoldTags.CARD).assertIsDisplayed()
        compose.onNode(hasText("12:3", substring = true) and hasAnyAncestor(hasTestTag(HoldTags.CARD))).assertExists()
        compose.onNodeWithTag(HoldTags.CANCEL).performClick()
        compose.onNodeWithText(str(R.string.ui_hold_stop_title)).assertIsDisplayed()
        compose.onNodeWithTag(HoldTags.REJOIN).performClick()
        compose.waitUntil(5_000) { FakeHoldApi.calls.isNotEmpty() }
        assertEquals("cancel:rejoin", FakeHoldApi.calls.last())
    }

    @Test
    fun noWaitingCardWithoutTheFlag() {
        launch("hold-waiting", noHoldForMe = true)
        compose.onNodeWithTag(HoldTags.CARD).assertDoesNotExist()
    }

    @Test
    fun settingsShowsTheGreetingOnlyWithTheFlag() {
        launch("hold-waiting", tab = "settings")
        openSettingsPage(SettingsGroup.CALLING)
        compose.onNodeWithTag(com.solutions5060.aria.ui.settings.HoldSettingsTags.ROW).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ui_hold_settings_greeting)).assertIsDisplayed()
        compose.onNodeWithTag(com.solutions5060.aria.ui.settings.HoldSettingsTags.ROW).performClick()
        compose.onNodeWithTag(com.solutions5060.aria.ui.settings.HoldSettingsTags.option(HoldGreeting.SILENCE)).performClick()
        scenario?.close()
        Fixtures.clear()

        launch("hold-waiting", tab = "settings", noHoldForMe = true)
        openSettingsPage(SettingsGroup.CALLING)
        compose.onNodeWithTag(CallingSectionTags.DND).assertExists()
        compose.onNodeWithTag(com.solutions5060.aria.ui.settings.HoldSettingsTags.ROW).assertDoesNotExist()
    }

    // ── Wide windows and store scenes ────────────────────────────────

    @Test
    fun theCallTopBarSpansTheWholeWindowWithOneCallOrTwo() {
        for (scene in listOf("in-call", "two-calls")) {
            launch(scene)
            val width = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
            val capsule = compose.onNodeWithTag(CallScreenTags.ENCRYPTED).fetchSemanticsNode().boundsInRoot
            val menu = compose.onNodeWithContentDescription(str(R.string.ui_call_more)).fetchSemanticsNode().boundsInRoot
            // Centred over the window, not over the caller column of a two-column landscape layout.
            assertEquals("$scene: capsule centre", width / 2, capsule.center.x, width * 0.03f)
            assertTrue("$scene: the overflow menu sits at the far edge", menu.right > width * 0.85f)
            scenario?.close()
        }
    }

    @Test
    fun theMoveToSceneOpensTheSheetWithTheSeatsOtherDevices() {
        launch("move-to")
        compose.onNodeWithText(str(R.string.move_sheet_title)).assertIsDisplayed()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Desk phone").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Desk phone").assertIsDisplayed()
        compose.onNodeWithText("Aria on Mac").assertIsDisplayed()
    }

    @Test
    fun theMessagesThreadSceneOpensItsConversation() {
        launch("messages-thread")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("3 works. Room B on the second floor.", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText("Perfect, see you at 3. I'll bring the signed copy.", substring = true)
            .onFirst().assertIsDisplayed()
    }

    @Test
    fun contactsShowTheFirstPersonBesideTheListWhenThereIsRoomForTwoPanes() {
        launch("main", tab = "contacts")
        val widthDp = context.resources.configuration.screenWidthDp.dp
        val panes = widthDp >= 600.dp && com.solutions5060.aria.ui.adaptive.PaneLayout.twoPaneWindow(widthDp)
        // The first person's numbers, each on its own row, appear only in the detail pane (a phone shows them in a sheet).
        val shown = compose.onAllNodesWithText("(555) 201-4499").fetchSemanticsNodes().isNotEmpty()
        assertEquals(panes, shown)
    }

    // ── Launch permissions ───────────────────────────────────────────

    @Test
    fun noSceneRaisesAPermissionDialogAtLaunch() {
        for (scene in listOf("onboarding", "main", "incoming", "in-call", "in-call-unencrypted", "two-calls", "call-waiting", "in-call-hold-for-me", "incoming-hold-return", "messages-thread", "move-to")) {
            launch(scene)
            scenario?.close()
        }
        for (t in listOf("contacts", "voicemail", "history", "settings")) {
            launch("main", tab = t)
            scenario?.close()
        }
    }
}
