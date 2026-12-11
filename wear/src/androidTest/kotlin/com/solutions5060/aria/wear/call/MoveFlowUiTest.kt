package com.solutions5060.aria.wear.call

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.watch.WatchCallTake
import com.solutions5060.aria.wear.ui.theme.WearTheme
import com.solutions5060.aria.wear.voicemail.AudioOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MoveFlowUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val desk = MoveDevice("r1", "Desk phone", "Yealink SIP-T54W", null, online = true, canPlaceCalls = true)
    private val pixel = MoveDevice("r2", "Pixel 9 Pro", null, null, online = true, canPlaceCalls = true, nearby = true)

    private class FakeActions(private val targets: List<MoveDevice>) : InCallActions {
        val moved = mutableListOf<MoveDevice>()
        override fun setMuted(muted: Boolean) = Unit
        override fun setHold(on: Boolean) = Unit
        override fun sendDtmf(digit: Char) = Unit
        override fun hangup() = Unit
        override fun adjustVolume(direction: Int): Float? = null
        override fun audioOutput(): AudioOutput = AudioOutput.SPEAKER
        override suspend fun moveTargets(): List<MoveDevice> = targets
        override suspend fun moveTo(device: MoveDevice): MoveOutcome {
            moved += device
            return MoveOutcome.Moved(device.label)
        }
    }

    private val active = WatchCall(
        key = "k1",
        callId = "c1",
        callToken = null,
        remote = "+13035550142",
        remoteName = "Alexandra Montgomery-Smith",
        direction = WatchCallDirection.INCOMING,
        phase = WatchCallPhase.Active,
        connectedAtElapsed = 1L,
    )

    @Test
    fun moreLeadsWithOneTapMoveToTheNearbyPhone() {
        val actions = FakeActions(listOf(desk, pixel))
        rule.setContent {
            WearTheme {
                InCallScreen(
                    call = active,
                    offer = null,
                    movedTo = null,
                    connecting = false,
                    onTalkElsewhere = {},
                    onClose = {},
                    actions = actions,
                )
            }
        }
        rule.onNodeWithContentDescription("More").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("Move to Pixel 9 Pro") > 0 }
        rule.onNodeWithText("Move to Pixel 9 Pro").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(listOf(pixel), actions.moved)
    }

    @Test
    fun aMoveItDidNotAskForRingsAsTakeCall() {
        rule.setContent {
            WearTheme {
                IncomingCallScreen(
                    call = active.copy(phase = WatchCallPhase.Ringing, connectedAtElapsed = null, movingFrom = "Pixel 9 Pro"),
                    onAnswer = {},
                    onDecline = {},
                )
            }
        }
        rule.onNodeWithContentDescription("Take call").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithContentDescriptionCount("Answer"))
    }

    @Test
    fun movingHereIsShownWhileThePullIsUnderWay() {
        rule.setContent {
            WearTheme {
                MovingHereScreen(
                    take = WatchCallTake("c9", "+13035550142", "Alexandra Montgomery-Smith", null, "Pixel 9 Pro"),
                    failed = false,
                    onTryAgain = {},
                    onClose = {},
                )
            }
        }
        rule.onNodeWithText("Moving here…").assertIsDisplayed()
    }

    @Test
    fun longNameFitsTwoLinesOnASmallRoundScreen() {
        rule.setContent {
            WearTheme {
                Box(Modifier.size(192.dp)) {
                    IncomingCallScreen(call = active.copy(phase = WatchCallPhase.Ringing, connectedAtElapsed = null), onAnswer = {}, onDecline = {})
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag(CALLER_NAME_TAG).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertTrue("lines: ${layout.lineCount}", layout.lineCount <= 2)
        assertFalse("the name was cut", layout.hasVisualOverflow)
        assertFalse("the name was ellipsized", layout.isLineEllipsized(layout.lineCount - 1))
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String): Int =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithContentDescriptionCount(text: String): Int =
        onAllNodes(androidx.compose.ui.test.hasContentDescription(text)).fetchSemanticsNodes().size
}
