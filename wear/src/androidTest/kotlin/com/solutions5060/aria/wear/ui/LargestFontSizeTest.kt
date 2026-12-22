package com.solutions5060.aria.wear.ui

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.lifecycle.Lifecycle
import java.io.File
import java.util.Locale
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.debug.ScreenGalleryActivity
import com.solutions5060.aria.wear.ui.components.PREVIEW_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.math.hypot

/**
 * Wear app quality WO-V1, WO-V14 and WO-V16 at the largest system font size: every screen of the
 * debug gallery, drawn with its made-up data, shows its text whole (no line cut off or ended in an
 * ellipsis, but for a list row's preview), at 12 sp or larger, and the screens that do not scroll keep every line inside the round.
 *
 * The largest size is 1.24 on Wear OS 6 (Settings > Display > Font size: 0.94 to 1.24). Run on a
 * small round (192 dp, "Wear OS Small Round"): that is where room runs out first. Scrolling screens
 * are swiped end to end. Test the opening viewport separately on both 192 dp and 228 dp rounds.
 * A correctly measured paragraph can still extend past the curved edge of the physical display.
 */
class LargestFontSizeTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val runDirectory = "aria-${java.util.UUID.randomUUID()}"
    private var previousScale: String? = null

    @Before
    fun largestFontSize() {
        val current = shell("settings get system font_scale").trim()
        check(current == "null" || current.toFloatOrNull() != null) { "Unknown font scale: $current" }
        previousScale = current
        setFontScale(LARGEST)
    }

    @After
    fun restoreFontSize() {
        previousScale?.let(::setFontScale)
    }

    private fun setFontScale(value: String) {
        val target = if (value == "null") "1.0" else value
        val expected = target.toFloat()
        shell("settings put system font_scale $target")
        // Wait in both directions. Otherwise the next test can still see 1.24
        // when the previous test's reset is about to reach the activity.
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        rule.waitUntil(timeoutMillis = 5_000) { app.resources.configuration.fontScale == expected }
        // Wear writes 1.0 back if the setting is deleted while another scale
        // is active. Remove the override only after the default takes effect.
        if (value == "null") shell("settings delete system font_scale")
    }

    @Test
    fun screensThatScrollShowEveryLineWhole() = check(SCROLLING, fixed = false)

    @Test
    fun screensThatDoNotScrollKeepEveryLineWholeAndInsideTheRound() = check(FIXED, fixed = true)

    @Test
    fun openingRowsFollowTheCurveAtTheLargestFontSize() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        if (!context.resources.configuration.isScreenRound) return
        val screens = mapOf(
            "home_offline" to R.string.wear_status_not_registered,
            "settings_offline" to R.string.wear_settings_language,
            "language" to R.string.wear_language_same_as_phone,
            "recents_incoming" to null,
            "forwarding_unset" to R.string.wear_dnd,
        )
        val problems = mutableSetOf<String>()
        for ((screen, expected) in screens) {
            withScreen(screen) {
                val label = expected?.let { id -> context.getString(id) } ?: "Demo Line 1"
                val titles = rule.onAllNodes(hasText(label), useUnmergedTree = true)
                titles[0].assertIsDisplayed()
                problems += textProblems(screen, fixed = true)
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun setupShowsTheCurrentStepAtFullSizeWithoutScrolling() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val steps = mapOf(
            "setup" to R.string.wear_pair_from_phone_body,
            "setup_sending" to R.string.wear_setup_sending,
            "setup_no_phone" to R.string.wear_setup_no_phone,
            "setup_check_phone" to R.string.wear_setup_check_phone,
            "setup_open_phone" to R.string.wear_setup_open_phone,
            "setup_needs_app" to R.string.wear_setup_needs_app,
            "setup_opening_play" to R.string.wear_setup_opening_play,
            "setup_play_opened" to R.string.wear_setup_play_opened,
            "setup_play_failed" to R.string.wear_setup_play_failed,
            "setup_link_error" to R.string.wear_setup_link_error,
        )
        val problems = mutableSetOf<String>()
        for (language in listOf("en", "de", "es", "fr")) {
            val context = app.createConfigurationContext(
                Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
            )
            for ((screen, id) in steps) {
                withScreen(screen, language) {
                    val step = rule.onNodeWithText(context.getString(id), useUnmergedTree = true)
                        .assertIsDisplayed().fetchSemanticsNode()
                    val bounds = step.boundsInRoot
                    // A paragraph may fit in the layout and still be scaled almost to a dot by a list.
                    assertTrue("$language $screen step is scaled out of view", bounds.height >= step.size.height * 0.95f)
                    val label = context.getString(when (screen) {
                        "setup", "setup_sending", "setup_play_opened" -> R.string.wear_setup_request
                        "setup_needs_app", "setup_opening_play" -> R.string.wear_setup_get_app
                        else -> R.string.wear_setup_retry
                    })
                    // A phone glyph alone can't distinguish opening Play from requesting setup.
                    val action = rule.onNodeWithText(label).assertIsDisplayed()
                    when (screen) {
                        "setup_sending", "setup_opening_play" -> action.assertIsNotEnabled()
                        else -> action.assertIsEnabled()
                    }
                    assertTrue("$language $screen overlaps setup", bounds.bottom <= action.fetchSemanticsNode().boundsInRoot.top)
                    problems += textProblems(screen, fixed = true).map { "$language $it" }
                    keepSetupFixture("$language-$screen")
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun incomingCallsPendingFitsTheRoundWatchInEveryLanguage() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        for (language in listOf("en", "de", "es", "fr")) {
            val context = app.createConfigurationContext(
                Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
            )
            withScreen("home_waiting_for_push", language) {
                rule.onNodeWithText(context.getString(R.string.wear_status_waiting_for_push), useUnmergedTree = true)
                    .assertIsDisplayed()
                rule.onNodeWithText(context.getString(R.string.wear_status_ready), substring = true).assertDoesNotExist()
                val problems = textProblems(language, fixed = true)
                assertTrue(problems.joinToString("\n"), problems.isEmpty())
                keepSetupFixture("$language-watch-pending")
            }
        }
    }

    /** Only the debug gallery's synthetic data is ever captured here. */
    private fun keepSetupFixture(name: String) {
        val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        val output = File(dir, "$runDirectory/$name.png")
        output.parentFile?.mkdirs()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        output.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test
    fun offscreenSignOutOnlyAcceptsATapAfterScrolling() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = context.resources.configuration
        if (!config.isScreenRound || config.screenWidthDp !in 192..228) return
        val confirmation = context.getString(R.string.wear_sign_out_confirm)
        withScreen("settings_offline") {
            // Inject real watch input at the bezel. A semantics click would skip hit testing.
            rule.onNodeWithText(context.getString(R.string.wear_settings_language)).assertIsDisplayed()
            val size = rule.onRoot().fetchSemanticsNode().size
            val x = size.width / 2
            shell("input tap $x ${size.height * 94 / 100}")
            rule.waitForIdle()
            rule.onNodeWithText(confirmation).assertDoesNotExist()

            // Scroll the list directly so the system tray cannot intercept the swipe.
            // Keep both taps on the device to exercise the actual touch targets.
            rule.onRoot().performTouchInput { swipeUp() }
            rule.waitForIdle()
            val button = rule.onNodeWithText(context.getString(R.string.wear_sign_out))
            rule.waitUntil(timeoutMillis = 3_000) { button.isDisplayed() }
            rule.onNodeWithText(confirmation).assertDoesNotExist()
            val target = button.fetchSemanticsNode().boundsInRoot.center
            shell("input tap ${target.x.toInt()} ${target.y.toInt()}")
            // Wear opens the confirmation in a separate window.
            rule.waitUntil(timeoutMillis = 3_000) { rule.onNodeWithText(confirmation).isDisplayed() }
            rule.onNodeWithText(confirmation).assertIsDisplayed()
        }
    }

    private fun withScreen(screen: String, language: String? = null, inspect: () -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, ScreenGalleryActivity::class.java)
            .putExtra("screen", screen)
            .putExtra("language", language)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        repeat(2) { attempt ->
            ActivityScenario.launch<ScreenGalleryActivity>(intent).use { scenario ->
                scenario.onActivity {
                    it.setTurnScreenOn(true)
                    it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    assertEquals("font scale on $screen", LARGEST.toFloat(), it.resources.configuration.fontScale, 0.001f)
                }
                // The Wear charging screen can interrupt a cold boot before or
                // during inspection. Moving a stopped activity to RESUMED can
                // stall behind it. Close and reopen the fixture at most once.
                fun interrupted() = attempt == 0 && when (scenario.state) {
                    Lifecycle.State.CREATED, Lifecycle.State.STARTED -> true
                    else -> false
                }
                rule.waitForIdle()
                rule.waitUntil(timeoutMillis = 5_000) {
                    interrupted() || (scenario.state == Lifecycle.State.RESUMED &&
                        rule.onAllNodes(isRoot()).fetchSemanticsNodes(atLeastOneRootRequired = false)
                            .any { !it.boundsInRoot.isEmpty })
                }
                if (interrupted()) return@use
                try {
                    inspect()
                    return
                } catch (e: IllegalStateException) {
                    // Never retry a layout assertion or a missing foreground root.
                    if (!interrupted() || e.message?.startsWith("No compose hierarchies") != true) throw e
                }
            }
        }
    }

    private fun check(screens: List<String>, fixed: Boolean) {
        val problems = mutableSetOf<String>()
        // `-e screens incall,number` narrows a run to those screens.
        val only = InstrumentationRegistry.getArguments().getString("screens")?.split(',')?.map { it.trim() }
        for (screen in screens.filter { only == null || it in only }) {
            withScreen(screen) {
                problems += textProblems(screen, fixed)
                if (!fixed) {
                    // To the top (a thread opens at its newest message), then down to the end.
                    repeat(SWIPES) {
                        rule.onRoot().performTouchInput { swipeDown() }
                        rule.waitForIdle()
                    }
                    repeat(SWIPES) {
                        problems += textProblems(screen, fixed)
                        rule.onRoot().performTouchInput { swipeUp() }
                        rule.waitForIdle()
                    }
                    problems += textProblems(screen, fixed)
                }
            }
        }
        assertTrue("At font scale $LARGEST:\n" + problems.sorted().joinToString("\n"), problems.isEmpty())
    }

    private fun textProblems(screen: String, fixed: Boolean): List<String> {
        val root = rule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        val side = root.size.width.toFloat()
        val center = Offset(side / 2f, root.size.height / 2f)
        return rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .flatMap { node -> problemsOf(screen, node, fixed, center, side / 2f) }
    }

    private fun problemsOf(screen: String, node: SemanticsNode, fixed: Boolean, center: Offset, radius: Float): List<String> {
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val layout = results.firstOrNull() ?: return emptyList()
        val text = layout.layoutInput.text.text
        if (text.isBlank() || layout.lineCount == 0) return emptyList()
        val problems = mutableListOf<String>()
        val size = layout.layoutInput.style.fontSize
        if (size.isSp && size.value < MIN_SP) problems += "$screen: \"$text\" is ${size.value} sp"
        // A list row's preview of a message or a transcript may end in an ellipsis: the next screen shows it whole.
        val preview = node.config.getOrNull(SemanticsProperties.TestTag) == PREVIEW_TAG
        // A wide line is judged by the glyphs: the semantics' layout of a plain text node can report a
        // width overflow where every line is in fact inside the box.
        val tooWide = (0 until layout.lineCount).any { layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + TOLERANCE_PX }
        val cut = layout.isLineEllipsized(layout.lineCount - 1) || layout.didOverflowHeight || tooWide
        if (!preview && cut) problems += "$screen: \"$text\" is cut"
        if (fixed) {
            // Use actual rendered positions. A scaling list transforms the entire row.
            val coordinates = node.layoutInfo.coordinates
            if (screen !in FIXED && node.boundsInRoot.isEmpty) return problems
            for (line in 0 until layout.lineCount) {
                val left = layout.getLineLeft(line)
                val right = layout.getLineRight(line)
                // The glyphs' own height, not the line's: the extra leading may run past the round.
                val top = layout.getLineTop(line) + (layout.getLineBottom(line) - layout.getLineTop(line)) * 0.15f
                val bottom = layout.getLineBottom(line) - (layout.getLineBottom(line) - layout.getLineTop(line)) * 0.15f
                val outside = listOf(Offset(left, top), Offset(right, top), Offset(left, bottom), Offset(right, bottom))
                    .map { coordinates.localToRoot(it) }
                    .any { hypot(it.x - center.x, it.y - center.y) > radius + TOLERANCE_PX }
                if (outside) problems += "$screen: \"$text\" line ${line + 1} runs past the round"
            }
        }
        return problems
    }

    private fun shell(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    private companion object {
        const val LARGEST = "1.24"
        const val MIN_SP = 12f
        const val SWIPES = 8
        const val TOLERANCE_PX = 1f

        /** Gallery screens drawn as scrolling lists. */
        val SCROLLING = listOf(
            "home", "home_callbanner", "talkon", "talkon_failed", "recents", "forward_destination",
            "voicemail", "voicemail_detail", "voicemail_playing", "voicemail_no_output", "forwarding",
            "forwarding_error", "forwarding_load_failed", "messages", "messages_failed", "thread",
            "thread_replying", "chat", "settings", "language", "incall_more", "ended",
            "moving_here_failed", "home_offline", "settings_offline", "recents_incoming", "forwarding_unset",
        )

        /** Gallery screens with a fixed layout: everything must fit the round at once. */
        val FIXED = listOf(
            "number", "keypad", "incoming", "incoming_moving", "incall", "incall_muted", "incall_volume",
            "incall_moved", "dtmf", "moving_here", "setup",
        )
    }
}
