package com.solutions5060.aria

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.solutions5060.aria.service.NetworkSnapshot
import com.solutions5060.aria.service.TransferStatus
import kotlinx.coroutines.flow.MutableStateFlow
import com.solutions5060.aria.ui.RestoringAccounts
import com.solutions5060.aria.ui.settings.TransferSetting
import com.solutions5060.aria.ui.theme.AriaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhoneTransferTest {
    @get:Rule val rule = createComposeRule()

    @Test fun lockedTransferOffersDeviceSecuritySettingsAndManualSetup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var security = false
        var manual = false
        rule.setContent { AriaTheme {
            RestoringAccounts(onRetry = { security = true }, needsLock = true) { manual = true }
        } }
        rule.onNodeWithText(context.getString(R.string.transfer_lock_needed)).assertExists()
        rule.onNodeWithText(context.getString(R.string.transfer_security_settings)).performClick()
        rule.onNodeWithTag("transfer_manual").performClick()
        rule.runOnIdle { assertTrue(security && manual) }
    }

    @Test fun restoreRetriesOnceWhenTheNewPhoneGetsOnline() {
        val network = MutableStateFlow(NetworkSnapshot(online = false))
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        rule.setContent { AriaTheme {
            RestoringAccounts(onRetry = { attempts.incrementAndGet() }, network = network) {}
        } }
        rule.runOnIdle { assertTrue(attempts.get() == 0) }
        network.value = NetworkSnapshot(online = true, validated = false)
        rule.runOnIdle { assertTrue(attempts.get() == 0) }
        network.value = NetworkSnapshot(online = true, validated = true)
        rule.waitUntil(5_000) { attempts.get() == 1 }
        network.value = NetworkSnapshot(online = false)
        rule.waitForIdle()
        network.value = NetworkSnapshot(online = true, validated = true)
        rule.runOnIdle { assertTrue(attempts.get() == 1) }
    }

    @Test fun slowRestoreCanBeSkippedForManualSetup() {
        var manual = false
        rule.setContent { AriaTheme { RestoringAccounts { manual = true } } }
        rule.onNodeWithTag("transfer_manual").performClick()
        rule.runOnIdle { assertTrue(manual) }
    }

    @Test fun knownBackupCanRetryWithoutRepeatingSetup() {
        var retry = false
        var manual = false
        rule.setContent { AriaTheme { RestoringAccounts(onRetry = { retry = true }) { manual = true } } }
        rule.onNodeWithTag("transfer_retry").performClick()
        rule.runOnIdle { assertTrue(retry && !manual) }
        rule.onNodeWithTag("transfer_manual").performClick()
        rule.runOnIdle { assertTrue(manual) }
    }

    @Test fun accountTransferExplainsNearbyOnlyAndCanBeSwitchedOff() {
        var status by mutableStateOf(TransferStatus.NEARBY)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        rule.setContent {
            AriaTheme {
                TransferSetting(status) { status = if (it) TransferStatus.WAITING else TransferStatus.OFF }
            }
        }
        val toggle = rule.onNode(isToggleable() and hasAnyAncestor(hasTestTag("automatic_account_transfer")))
        rule.onNodeWithText(context.getString(R.string.transfer_nearby)).assertExists()
        toggle.assertIsOn().performClick()
        rule.onNodeWithText(context.getString(R.string.transfer_off)).assertExists()
        toggle.assertIsOff().performClick()
        toggle.assertIsOn()
        rule.onNodeWithText(context.getString(R.string.transfer_waiting)).assertExists()
    }
}
