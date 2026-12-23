package com.solutions5060.aria

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.solutions5060.aria.fixtures.FixtureData
import com.solutions5060.aria.fixtures.FixtureSet
import com.solutions5060.aria.fixtures.Fixtures
import com.solutions5060.aria.ui.history.HistoryScreen
import com.solutions5060.aria.ui.theme.AriaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HistoryCallerTest {
    @get:Rule
    val rule = createComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val unknown = context.getString(R.string.caller_unknown)
    private val support = FixtureData.phoneLines.lines.last().id
    private val dialed = mutableListOf<Pair<String, String?>>()

    @After
    fun clear() = rule.runOnUiThread { Fixtures.clear() }

    private fun showCalls() {
        val fixture = FixtureSet.standard(multipleLines = true)
        // The first fixture number belongs to a saved contact. Its name and photo must stay hidden.
        val privateCall = fixture.history.first().copy(
            remoteName = "Private", missed = true, durationSeconds = 0,
            lineId = support,
        )
        val forwarded = fixture.history[1].copy(
            remoteUri = "SIPS:204@192.0.2.10:5061", remoteName = "office.example", lineId = support,
        )
        rule.runOnUiThread { Fixtures.install(fixture.copy(history = listOf(privateCall, forwarded))) }
        rule.setContent { AriaTheme { HistoryScreen { address, line -> dialed.add(address to line) } } }
        rule.waitForIdle()
        rule.onAllNodesWithText(unknown).onFirst().assertIsDisplayed()
        rule.onAllNodesWithText("204").onFirst().assertIsDisplayed()
        assertNoPrivateDetails()
    }

    @Test
    fun privateRowOpensDetailsAndHasNoDialAction() {
        showCalls()
        captureFixture("history-private")
        rule.onAllNodesWithText(unknown).onFirst().performTouchInput { swipeRight() }
        rule.waitForIdle()
        rule.onAllNodesWithText(unknown).onFirst().performTouchInput { click() }
        rule.waitForIdle()
        rule.onAllNodesWithText("Support").onFirst().assertIsDisplayed()
        assertNoPrivateDetails()
        rule.onAllNodesWithText(context.getString(R.string.ui_history_call_name, unknown)).fetchSemanticsNodes()
            .also { assertTrue(it.isEmpty()) }
        assertTrue(dialed.isEmpty())
        captureFixture("history-private-details")
    }

    @Test
    fun returningAForwardedCallUsesItsAddressAndTheReceivingLine() {
        showCalls()
        rule.onAllNodesWithText("204").onFirst().performTouchInput { click() }
        rule.runOnIdle {
            assertEquals(listOf("sips:204@192.0.2.10:5061" to support), dialed)
            assertEquals(null, Fixtures.phoneLines.value.outboundId)
        }
    }

    private fun assertNoPrivateDetails() {
        for (text in listOf("Amelia Chen", "4410", "Private", "192.0.2.10", "office.example", "support.example.com", "sip:")) {
            val exposed = hasText(text, substring = true) or hasContentDescription(text, substring = true)
            assertTrue(text, rule.onAllNodes(exposed, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        }
    }
}
