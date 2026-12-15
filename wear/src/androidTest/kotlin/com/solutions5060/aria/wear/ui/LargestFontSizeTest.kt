package com.solutions5060.aria.wear.ui

import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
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
 * are swiped through end to end; their rows may pass under the round's edge as they scroll.
 */
class LargestFontSizeTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private var previousScale: String = "1.0"

    @Before
    fun largestFontSize() {
        previousScale = shell("settings get system font_scale").trim().takeIf { it.toFloatOrNull() != null } ?: "1.0"
        shell("settings put system font_scale $LARGEST")
        // The new configuration reaches this process a moment later.
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val until = System.currentTimeMillis() + 5_000L
        while (app.resources.configuration.fontScale != LARGEST.toFloat() && System.currentTimeMillis() < until) {
            Thread.sleep(100L)
        }
    }

    @After
    fun restoreFontSize() {
        shell("settings put system font_scale $previousScale")
    }

    @Test
    fun screensThatScrollShowEveryLineWhole() = check(SCROLLING, fixed = false)

    @Test
    fun screensThatDoNotScrollKeepEveryLineWholeAndInsideTheRound() = check(FIXED, fixed = true)

    private fun check(screens: List<String>, fixed: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val problems = mutableSetOf<String>()
        // `-e screens incall,number` narrows a run to those screens.
        val only = InstrumentationRegistry.getArguments().getString("screens")?.split(',')?.map { it.trim() }
        for (screen in screens.filter { only == null || it in only }) {
            val intent = Intent(context, ScreenGalleryActivity::class.java)
                .putExtra("screen", screen)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<ScreenGalleryActivity>(intent).use { scenario ->
                scenario.onActivity { assertEquals("font scale on $screen", LARGEST.toFloat(), it.resources.configuration.fontScale, 0.001f) }
                rule.waitForIdle()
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
            val at = node.positionInRoot
            for (line in 0 until layout.lineCount) {
                val left = at.x + layout.getLineLeft(line)
                val right = at.x + layout.getLineRight(line)
                // The glyphs' own height, not the line's: the extra leading may run past the round.
                val top = at.y + layout.getLineTop(line) + (layout.getLineBottom(line) - layout.getLineTop(line)) * 0.15f
                val bottom = at.y + layout.getLineBottom(line) - (layout.getLineBottom(line) - layout.getLineTop(line)) * 0.15f
                val outside = listOf(Offset(left, top), Offset(right, top), Offset(left, bottom), Offset(right, bottom))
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
            "home", "home_callbanner", "setup", "talkon", "talkon_failed", "recents", "forward_destination",
            "voicemail", "voicemail_detail", "voicemail_playing", "voicemail_no_output", "forwarding",
            "forwarding_error", "forwarding_load_failed", "messages", "messages_failed", "thread",
            "thread_replying", "chat", "settings", "language", "incall_more", "ended",
            "moving_here_failed",
        )

        /** Gallery screens with a fixed layout: everything must fit the round at once. */
        val FIXED = listOf(
            "number", "keypad", "incoming", "incoming_moving", "incall", "incall_muted", "incall_volume",
            "incall_moved", "dtmf", "moving_here",
        )
    }
}
