package com.solutions5060.aria

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.solutions5060.aria.ui.settings.SettingsGroup
import com.solutions5060.aria.ui.settings.SettingsInputs
import com.solutions5060.aria.ui.settings.SettingsLayout
import com.solutions5060.aria.ui.settings.SettingsMaxWidth
import com.solutions5060.aria.ui.settings.SettingsMenu
import com.solutions5060.aria.ui.settings.SettingsRow
import com.solutions5060.aria.ui.settings.SettingsTags
import com.solutions5060.aria.ui.settings.WatchAutoSetupSwitch
import com.solutions5060.aria.ui.settings.WatchSection
import com.solutions5060.aria.ui.settings.WatchSectionTags
import com.solutions5060.aria.ui.theme.AriaTheme
import com.solutions5060.aria.ui.theme.Spacing
import com.solutions5060.aria.watch.WatchNode
import com.solutions5060.aria.watch.WatchPairingStatus
import com.solutions5060.aria.watch.WatchSettingsStatus
import com.solutions5060.aria.watch.WatchSetupRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/** The real Settings controls, with synthetic watch identities. No account, device, or network access. */
@RunWith(AndroidJUnit4::class)
class WatchRecoveryTest {
    @get:Rule val rule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val pixel = WatchNode("original", "Pixel Watch")
    private val other = WatchNode("other", "Pixel Watch")
    private val nearby = listOf(other, pixel)
    private val saved = WatchPairingStatus.Paired(pixel.displayName)
    private val reconnect = WatchSetupRules.settings(nearby, nearby, saved, pairedNodeId = pixel.id)
    private var status by mutableStateOf<WatchSettingsStatus>(reconnect)
    private var language by mutableStateOf("en")
    private var scale by mutableStateOf(1f)
    private val actions = mutableListOf<String>()

    private fun show() {
        rule.setContent {
            val config = Configuration(LocalConfiguration.current).apply {
                setLocale(Locale.forLanguageTag(language))
                fontScale = scale
            }
            val localized = context.createConfigurationContext(config)
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides config,
                LocalDensity provides Density(LocalDensity.current.density, scale),
            ) {
                AriaTheme {
                    Surface(Modifier.widthIn(max = SettingsMaxWidth).fillMaxWidth().testTag("watch.example")) {
                        Column(
                            Modifier.padding(Spacing.screen),
                            verticalArrangement = Arrangement.spacedBy(Spacing.rowGap),
                        ) {
                            Text(
                                stringResource(R.string.ui_settings_watch),
                                style = MaterialTheme.typography.headlineMedium,
                                modifier = Modifier.padding(bottom = Spacing.md),
                            )
                            WatchSection(
                                status = status,
                                onInstall = { actions += "install:$it" },
                                onSetUp = { actions += "setup:$it" },
                                onRemove = { actions += "remove" },
                                onRefresh = { actions += "refresh" },
                            )
                            WatchAutoSetupSwitch(enabled = false, onChange = {})
                        }
                    }
                }
            }
        }
    }

    @Test fun reinstallWithoutNotificationsCanBeConfirmedOnlyOnTheOriginalWatch() {
        show()
        val again = rule.onNodeWithTag(WatchSectionTags.RECONNECT)
        again.assertIsDisplayed().performClick()
        rule.onNodeWithText(context.createConfigurationContext(Configuration(context.resources.configuration).apply {
            setLocale(Locale.ENGLISH)
        }).getString(R.string.action_cancel)).performClick()
        rule.runOnIdle { assertTrue(actions.isEmpty()) }
        again.performClick()
        rule.onNodeWithTag(WatchSectionTags.CONFIRM).assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(listOf("setup:original"), actions) }
    }

    @Test fun losingTheOriginalWatchClosesConfirmationAndKeepsRemoveAvailable() {
        show()
        rule.onNodeWithTag(WatchSectionTags.RECONNECT).performClick()
        rule.onNodeWithTag(WatchSectionTags.CONFIRM).assertIsDisplayed()
        rule.runOnIdle {
            status = WatchSetupRules.settings(listOf(other), listOf(other), saved, pairedNodeId = pixel.id)
        }
        rule.onNodeWithTag(WatchSectionTags.CONFIRM).assertDoesNotExist()
        rule.onNodeWithTag(WatchSectionTags.RECONNECT).assertDoesNotExist()
        rule.onNodeWithTag(WatchSectionTags.ACTION).performClick()
        rule.runOnIdle { assertEquals(listOf("remove"), actions) }
    }

    @Test fun wearOsSearchFindsTheSetupAction() = search("Wear OS")

    @Test fun recoverySearchFindsTheSetupAction() = search(context.getString(R.string.watch_set_up_again))

    private fun search(query: String) {
        rule.setContent {
            AriaTheme {
                SettingsMenu(
                    groups = SettingsLayout.groups(SettingsInputs(signedIn = true, watchShown = true)),
                    accountSummary = "Primary",
                    multipleAccounts = false,
                    avatar = {},
                    destinations = emptyMap(),
                ) { row ->
                    if (row == SettingsRow.WATCH_STATUS) {
                        WatchSection(
                            status = reconnect,
                            onInstall = {}, onSetUp = {}, onRemove = {}, onRefresh = {},
                        )
                    }
                }
            }
        }
        val input = rule.onNodeWithTag(SettingsTags.SEARCH)
        input.performTextInput(query)
        rule.onNodeWithTag(SettingsTags.group(SettingsGroup.WATCH)).assertIsDisplayed()
        input.performImeAction()
        rule.onNodeWithTag(SettingsTags.page(SettingsGroup.WATCH)).assertIsDisplayed()
        rule.onNodeWithTag(WatchSectionTags.RECONNECT).assertIsDisplayed()
    }

    @Test fun aMissingAppOpensOnlyTheSavedWatchListingAndNeverSendsAnAccount() {
        status = WatchSetupRules.settings(listOf(other), nearby, saved, pairedNodeId = pixel.id)
        show()
        keep("watch-repair-install")
        rule.onNodeWithTag(WatchSectionTags.RECONNECT).performClick()
        rule.runOnIdle { assertEquals(listOf("install:original"), actions) }
    }

    @Test fun discoveryErrorOffersRefreshAndRecoveryWithoutLeavingSettings() {
        status = WatchSettingsStatus.Unavailable
        show()
        rule.onNodeWithTag(WatchSectionTags.ACTION).assertDoesNotExist()
        keep("watch-repair-refresh")
        rule.onNodeWithTag(WatchSectionTags.REFRESH).performClick()
        rule.runOnIdle {
            assertEquals(listOf("refresh"), actions)
            status = WatchSettingsStatus.Ready(pixel)
        }
        keep("watch-repair-ready")
        rule.onNodeWithTag(WatchSectionTags.ACTION).performClick()
        rule.runOnIdle { assertEquals(listOf("refresh", "setup:original"), actions) }
    }

    @Test fun recoveryActionsRemainReachableAtLargerTextSizesInAllLanguages() {
        show()
        for (lang in listOf("en", "es", "fr", "de")) {
            for (font in listOf(1f, 1.3f)) {
                rule.runOnIdle { language = lang; scale = font }
                rule.onNodeWithTag(WatchSectionTags.ACTION).assertIsDisplayed()
                rule.onNodeWithTag(WatchSectionTags.RECONNECT).assertIsDisplayed()
                keep("watch-repair-$lang-${if (font > 1f) "large" else "standard"}")
            }
        }
    }

    private companion object {
        // Scoped storage can retain earlier test output across an app reinstall.
        val outputDirectory = "recovery-" + java.util.UUID.randomUUID()
    }

    private fun keep(name: String) {
        val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        val image = rule.onNodeWithTag("watch.example").captureToImage().asAndroidBitmap()
        File(dir, "$outputDirectory/$name.png").apply { parentFile?.mkdirs() }.outputStream().use {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
