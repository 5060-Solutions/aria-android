package com.solutions5060.aria.wear.keypad

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.wear.ui.theme.WearTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** The ring on a 41 mm class screen (192 dp), the smallest it ships on. */
class RingKeypadTest {
    @get:Rule
    val rule = createComposeRule()

    private val sent = mutableListOf<Char>()

    private fun ring() {
        rule.setContent {
            WearTheme {
                Box(Modifier.size(192.dp)) { RingKeypad(onKey = { sent += it }) {} }
            }
        }
    }

    /** A point inside [key]'s wedge, [frac] of the way from the inner circle to the edge, [offsetDeg] off its center line. */
    private fun pointIn(key: Char, side: Float, frac: Float, offsetDeg: Double): Offset {
        val c = side / 2
        val inner = c * RingGeometry.INNER_RADIUS_FRACTION
        val r = inner + (c - inner) * frac
        val a = Math.toRadians(RingGeometry.KEYS.indexOf(key) * 30.0 + offsetDeg)
        return Offset((c + r * sin(a)).toFloat(), (c - r * cos(a)).toFloat())
    }

    @Test
    fun tappingEachKeySendsItOnLift() {
        ring()
        for (k in RingGeometry.KEYS) {
            rule.onNodeWithTag(RING_KEYPAD_TAG).performTouchInput {
                val (x, y) = RingGeometry.keyCenter(k, width.toFloat())
                down(Offset(x, y))
                up()
            }
        }
        rule.runOnIdle { assertEquals(RingGeometry.KEYS, sent) }
    }

    @Test
    fun theWholeWedgeIsTheKey() {
        // Near the inner circle and at the bezel, a few degrees inside each side line.
        ring()
        for (k in RingGeometry.KEYS) {
            for ((frac, deg) in listOf(0.08f to -12.0, 0.08f to 12.0, 0.97f to -13.0, 0.97f to 13.0)) {
                rule.onNodeWithTag(RING_KEYPAD_TAG).performTouchInput {
                    down(pointIn(k, width.toFloat(), frac, deg))
                    up()
                }
            }
        }
        rule.runOnIdle { assertEquals(RingGeometry.KEYS.flatMap { k -> List(4) { k } }, sent) }
    }

    @Test
    fun slidingSendsOnlyTheKeyUnderTheFingerAtLift() {
        ring()
        rule.onNodeWithTag(RING_KEYPAD_TAG).performTouchInput {
            val w = width.toFloat()
            down(pointIn('4', w, 0.5f, 0.0))
            moveTo(pointIn('4', w, 0.5f, 14.0))
            moveTo(pointIn('5', w, 0.5f, -10.0))
            moveTo(pointIn('5', w, 0.5f, 0.0))
            up()
        }
        rule.runOnIdle { assertEquals(listOf('5'), sent) }
    }

    @Test
    fun liftingInTheMiddleSendsNothing() {
        ring()
        rule.onNodeWithTag(RING_KEYPAD_TAG).performTouchInput {
            val w = width.toFloat()
            down(pointIn('2', w, 0.5f, 0.0))
            moveTo(Offset(w / 2, w / 2))
            up()
            down(Offset(w / 2, w / 2))
            up()
        }
        rule.runOnIdle { assertEquals(emptyList<Char>(), sent) }
    }

    @Test
    fun holdingZeroStillSendsTheLongPressNotTheKey() {
        val long = mutableListOf<Char>()
        rule.setContent {
            WearTheme {
                Box(Modifier.size(192.dp)) { RingKeypad(onKey = { sent += it }, onLongKey = { long += it }) {} }
            }
        }
        rule.onNodeWithTag(RING_KEYPAD_TAG).performTouchInput {
            val (x, y) = RingGeometry.keyCenter('0', width.toFloat())
            down(Offset(x, y))
            // A finger held still: no move events at all.
            advanceEventTime(800)
            up()
        }
        rule.runOnIdle {
            assertEquals(listOf('0'), long)
            assertEquals(emptyList<Char>(), sent)
        }
    }

    @Test
    fun talkBackCanPressEveryKey() {
        ring()
        for (k in RingGeometry.KEYS) {
            rule.onNodeWithTag(ringKeyTag(k)).performSemanticsAction(SemanticsActions.OnClick)
        }
        rule.runOnIdle { assertEquals(RingGeometry.KEYS, sent) }
    }

    @Test
    fun dialPadTypesDeletesAndCalls() {
        var called: String? = null
        rule.setContent {
            WearTheme {
                Box(Modifier.size(192.dp)) {
                    var typed by remember { mutableStateOf("") }
                    DialPad(
                        number = typed,
                        onKey = { typed = Keypad.append(typed, it) },
                        onBackspace = { typed = Keypad.backspace(typed) },
                        onClear = { typed = "" },
                        onCall = { called = typed },
                        onQuickCall = null,
                    )
                }
            }
        }
        for (k in "303") {
            rule.onNodeWithTag(RING_KEYPAD_TAG).performTouchInput {
                val (x, y) = RingGeometry.keyCenter(k, width.toFloat())
                down(Offset(x, y))
                up()
            }
        }
        rule.onNodeWithText("303").assertIsDisplayed()
        rule.onNodeWithContentDescription("Delete").performClick()
        rule.onNodeWithText("30").assertIsDisplayed()
        rule.onNodeWithContentDescription("Call").performClick()
        rule.runOnIdle { assertEquals("30", called) }
    }
}
