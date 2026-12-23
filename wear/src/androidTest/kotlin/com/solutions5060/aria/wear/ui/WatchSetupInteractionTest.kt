package com.solutions5060.aria.wear.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import androidx.wear.compose.material3.AppScaffold
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.watch.WatchSetupAnswer
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.account.SetupPhone
import com.solutions5060.aria.wear.account.WatchSetupAsker
import com.solutions5060.aria.wear.ui.theme.WearTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Real setup screen and taps, with the phone and Play simulated at the Data Layer boundary. */
class WatchSetupInteractionTest {
    @get:Rule
    val rule = createComposeRule()

    private var phone: SetupPhone? = null
    private var onChange: (() -> Unit)? = null
    private val listings = mutableListOf<String>()
    private val requests = mutableListOf<String>()
    private val opened = CompletableDeferred<Unit>()
    private val asker = WatchSetupAsker(
        findPhone = { phone },
        openPlay = { listings += it; opened.await() },
        send = { node, path, bytes ->
            assertEquals(WatchPaths.SETUP_REQUEST, path)
            assertTrue(bytes.isEmpty())
            requests += node
        },
    )

    private fun show() {
        rule.setContent {
            WearTheme {
                AppScaffold {
                    PairFromPhoneScreen(asker) { refresh ->
                        onChange = refresh
                        { onChange = null }
                    }
                }
            }
        }
    }

    private fun visible(id: Int) = rule.onNodeWithText(
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id),
    ).also { node ->
        rule.waitUntil(timeoutMillis = 5_000) { node.isDisplayed() }
        node.assertIsDisplayed()
    }

    @Test fun reconnectInstallThenRequestSetupOnTheSamePhone() {
        show()
        visible(R.string.wear_setup_no_phone)
        rule.runOnIdle {
            phone = SetupPhone("paired", false)
            requireNotNull(onChange).invoke()
        }
        visible(R.string.wear_setup_needs_app)
        assertTrue(listings.isEmpty() && requests.isEmpty())
        visible(R.string.wear_setup_get_app).performTouchInput { click() }
        visible(R.string.wear_setup_opening_play)
        visible(R.string.wear_setup_get_app).assertIsNotEnabled()
        assertEquals(listOf("paired"), listings)
        rule.runOnIdle { opened.complete(Unit) }
        visible(R.string.wear_setup_play_opened)
        rule.runOnIdle {
            phone = SetupPhone("paired", true)
            requireNotNull(onChange).invoke()
        }
        visible(R.string.wear_pair_from_phone_body)
        assertTrue(requests.isEmpty())
        visible(R.string.wear_setup_request).performTouchInput { click() }
        visible(R.string.wear_setup_sending)
        visible(R.string.wear_setup_request).assertIsNotEnabled()
        assertEquals(listOf("paired"), requests)
        rule.runOnIdle { asker.onAnswer("paired", WatchSetupAnswer.NOTIFIED) }
        visible(R.string.wear_setup_check_phone)

        // Uninstalling the companion dismisses the phone's notification. Show
        // installation again, then let the user request a fresh notification.
        rule.runOnIdle {
            phone = SetupPhone("paired", false)
            requireNotNull(onChange).invoke()
        }
        visible(R.string.wear_setup_needs_app)
        visible(R.string.wear_setup_get_app)
        rule.runOnIdle {
            phone = SetupPhone("paired", true)
            requireNotNull(onChange).invoke()
        }
        visible(R.string.wear_pair_from_phone_body)
        visible(R.string.wear_setup_request).performTouchInput { click() }
        visible(R.string.wear_setup_sending)
        rule.runOnIdle { asker.onAnswer("paired", WatchSetupAnswer.NOTIFIED) }
        visible(R.string.wear_setup_check_phone)
        assertEquals(listOf("paired", "paired"), requests)
        assertEquals(1, listings.size)
    }

    @Test fun blockedNotificationShowsManualSetupWithoutOpeningPlay() {
        phone = SetupPhone("paired", true)
        show()
        visible(R.string.wear_pair_from_phone_body)
        visible(R.string.wear_setup_request).performTouchInput { click() }
        visible(R.string.wear_setup_sending)
        rule.runOnIdle { asker.onAnswer("paired", WatchSetupAnswer.OPEN_PHONE) }
        visible(R.string.wear_setup_open_phone)
        assertEquals(listOf("paired"), requests)
        assertTrue(listings.isEmpty())
    }
}
