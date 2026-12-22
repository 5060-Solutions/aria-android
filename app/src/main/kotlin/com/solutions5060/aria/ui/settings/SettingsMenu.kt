package com.solutions5060.aria.ui.settings

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.solutions5060.aria.R
import com.solutions5060.aria.call.CodecOrder
import com.solutions5060.aria.call.CodecPreferences
import com.solutions5060.aria.ui.components.AriaIcon
import com.solutions5060.aria.ui.components.AriaScreen
import com.solutions5060.aria.ui.components.SearchField
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.AriaShapes
import com.solutions5060.aria.ui.theme.Sizes
import com.solutions5060.aria.ui.theme.Spacing

private val SettingsGroup.icon get() = when (this) {
    SettingsGroup.ACCOUNT -> AriaIcons.Person
    SettingsGroup.CALLING -> AriaIcons.Call
    SettingsGroup.RECORDING_TRANSCRIPTION -> AriaIcons.Recordings
    SettingsGroup.WATCH -> R.drawable.ic_watch
    SettingsGroup.SECURITY -> AriaIcons.Secure
    SettingsGroup.APPEARANCE -> AriaIcons.Palette
    SettingsGroup.ADVANCED -> AriaIcons.Tune
    SettingsGroup.ABOUT -> AriaIcons.Info
}

private fun Resources.entry(row: SettingsRow): SettingsEntry {
    fun label(id: Int, vararg aliases: String) = SettingsEntry(row, getString(id), aliases.toList())
    return when (row) {
        SettingsRow.PROFILE -> label(R.string.ui_settings_account)
        SettingsRow.YOUR_PHOTO -> label(R.string.directory_your_photo)
        SettingsRow.LAST_ERROR -> label(R.string.ui_connection_last_error)
        SettingsRow.SERVER -> label(R.string.ui_settings_server, "SIP")
        SettingsRow.CONNECT_OR_SCAN -> label(R.string.line_add, getString(R.string.ui_settings_connect),
            getString(R.string.ui_connection_reconnect), getString(R.string.ui_settings_scan_qr),
            getString(R.string.line_accounts), getString(R.string.ui_onboarding_manual),
            getString(R.string.ui_onboarding_open_link), getString(R.string.line_outgoing))
        SettingsRow.ACCOUNT_TRANSFER -> label(R.string.transfer_title, getString(R.string.transfer_search), "Google")
        SettingsRow.DO_NOT_DISTURB -> label(R.string.settings_dnd, "DND")
        SettingsRow.FORWARDING -> label(R.string.forwarding_title)
        SettingsRow.CALL_HANDOFF -> label(R.string.handoff_title, getString(R.string.handoff_ble), getString(R.string.handoff_auto_leave))
        SettingsRow.HOLD_GREETING -> label(R.string.ui_hold_settings_greeting)
        SettingsRow.CALLER_VERIFICATION -> label(R.string.settings_caller_verification)
        SettingsRow.WATCH_STATUS -> label(R.string.ui_settings_watch, "Wear OS",
            getString(R.string.watch_setup_set_up), getString(R.string.watch_set_up_again))
        SettingsRow.WATCH_AUTO_SETUP -> label(R.string.ui_settings_watch_auto)
        SettingsRow.APP_LOCK -> label(R.string.app_lock_title, getString(R.string.app_lock_timeout_title))
        SettingsRow.REQUIRE_ENCRYPTION -> label(R.string.require_encryption_title, "SRTP")
        SettingsRow.RECORDINGS -> label(R.string.recordings_title)
        SettingsRow.ON_DEVICE_TRANSCRIPTION -> label(R.string.ui_settings_on_device,
            getString(R.string.transcription_kind_summaries), getString(R.string.transcription_download))
        SettingsRow.TRANSCRIPTS -> label(R.string.ui_settings_transcripts)
        SettingsRow.THEME -> label(R.string.ui_settings_theme,
            getString(R.string.ui_settings_theme_light), getString(R.string.ui_settings_theme_dark),
            getString(R.string.ui_settings_theme_system))
        SettingsRow.LANGUAGE -> label(R.string.ui_settings_language, "English", "Español", "Deutsch", "Français")
        SettingsRow.WALLPAPER_COLORS -> label(R.string.ui_settings_wallpaper_colors)
        SettingsRow.CODECS -> SettingsEntry(row, getString(R.string.codecs_title), CodecOrder.DEFAULT.map {
            CodecPreferences.label(it.codec) + " " + it.codec.name
        })
        SettingsRow.VIDEO_CALLS -> label(R.string.video_calls, getString(R.string.video_camera_off))
        SettingsRow.TRANSPORT -> label(R.string.ui_connection_transport, "SIP TLS", "UDP", "TCP")
        SettingsRow.DIAGNOSTICS -> label(R.string.ui_settings_diagnostics)
        SettingsRow.DEVICE_ID -> label(R.string.ui_settings_device_id)
        SettingsRow.EXTENSION_ID -> label(R.string.ui_settings_extension_id)
        SettingsRow.VERSION -> label(R.string.ui_settings_version)
        SettingsRow.DEVELOPER -> label(R.string.ui_settings_developer)
        SettingsRow.SIGN_OUT -> label(R.string.ui_settings_sign_out)
    }
}

@Composable
internal fun SettingsMenu(
    groups: List<Pair<SettingsGroup, List<SettingsRow>>>,
    accountSummary: String,
    multipleAccounts: Boolean,
    avatar: @Composable () -> Unit,
    destinations: Map<SettingsRow, () -> Unit>,
    content: @Composable (SettingsRow) -> Unit,
) {
    val resources = LocalResources.current
    val pages = remember(groups, multipleAccounts, LocalConfiguration.current) {
        groups.map { (group, rows) ->
            val title = if (group == SettingsGroup.CALLING && SettingsRow.VIDEO_CALLS !in rows) {
                R.string.settings_calling
            } else if (group == SettingsGroup.ACCOUNT && multipleAccounts) R.string.line_accounts else group.title
            SettingsPage(group, resources.getString(title), rows.map { resources.entry(it) })
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var selection by rememberSaveable { mutableStateOf<SettingsGroup?>(null) }
    val scroll = rememberScrollState()
    val focus = LocalFocusManager.current
    val results = remember(pages, query) { searchSettings(pages, query) }
    LaunchedEffect(query) { scroll.scrollTo(0) }
    val page = pages.firstOrNull { it.group == selection }
    LaunchedEffect(page?.group) {
        if (page == null) selection = null
    }
    fun open(result: SettingsResult) {
        focus.clearFocus()
        val navigate = result.entry?.let { destinations[it.row] }
        if (navigate != null) navigate() else selection = result.page.group
    }
    fun back() {
        if (selection != null) selection = null else {
            focus.clearFocus()
            query = ""
        }
    }
    BackHandler(enabled = page != null || query.isNotEmpty(), onBack = ::back)

    if (page != null) {
        val target = results.firstOrNull { it.page.group == selection }?.entry?.row
        AriaScreen(title = page.title, onBack = ::back) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = SettingsMaxWidth).fillMaxWidth()
                        .verticalScroll(rememberScrollState()).padding(horizontal = Spacing.screen)
                        .padding(bottom = Spacing.xxl).testTag(SettingsTags.page(page.group)),
                    verticalArrangement = Arrangement.spacedBy(Spacing.rowGap),
                ) {
                    for (item in page.entries) key(item.row) {
                        if (item.row == SettingsRow.SIGN_OUT) Spacer(Modifier.height(Spacing.md))
                        val requester = remember { BringIntoViewRequester() }
                        Box(Modifier.fillMaxWidth().bringIntoViewRequester(requester)) { content(item.row) }
                        if (target == item.row) LaunchedEffect(target) { requester.bringIntoView() }
                    }
                }
            }
        }
        return
    }

    Box(Modifier.fillMaxSize().statusBarsPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = SettingsMaxWidth).fillMaxWidth().padding(horizontal = Spacing.md)) {
            Text(
                stringResource(R.string.ui_tab_settings),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(vertical = Spacing.xs).semantics { heading() },
            )
            SearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = stringResource(R.string.settings_search),
                modifier = Modifier.testTag(SettingsTags.SEARCH),
                onSearch = {
                    if (query.isBlank() || results.isEmpty()) focus.clearFocus() else open(results.first())
                },
            )
            Column(
                Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                if (results.isEmpty()) {
                    Text(stringResource(R.string.settings_no_match), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.settings_try_search), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // The account stays separate from the preferences. Search
                // results are a single list, ranked by the matching labels.
                val blocks = if (query.isBlank()) results.groupBy { it.page.group == SettingsGroup.ACCOUNT }.values
                    else listOf(results)
                for (block in blocks) {
                    Surface(shape = AriaShapes.card, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column {
                            block.forEachIndexed { index, result ->
                                if (index > 0) HorizontalDivider(
                                    modifier = Modifier.padding(start = Spacing.xxl + Spacing.lg),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                )
                                val account = result.page.group == SettingsGroup.ACCOUNT
                                Row(
                                    modifier = Modifier.fillMaxWidth().heightIn(min = Sizes.iconButton)
                                        .testTag(SettingsTags.group(result.page.group))
                                        .clickable { open(result) }
                                        .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (account) avatar() else AriaIcon(
                                        result.page.group.icon, null, tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(result.entry?.label ?: result.page.title, style = MaterialTheme.typography.titleMedium)
                                        val detail = if (result.entry != null) result.page.title else accountSummary.takeIf { account }
                                        if (detail != null) {
                                            Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    AriaIcon(AriaIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
