package com.solutions5060.aria.ui.shell

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.ShortNavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.WideNavigationRail
import androidx.compose.material3.WideNavigationRailItem
import androidx.compose.material3.WideNavigationRailItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.TextAutoSize
import com.solutions5060.aria.R
import com.solutions5060.aria.ui.adaptive.isWideWindow
import com.solutions5060.aria.ui.components.AriaIcon
import com.solutions5060.aria.ui.components.AriaSnackbarHost
import com.solutions5060.aria.ui.components.LocalSnackbarHostState
import com.solutions5060.aria.ui.theme.AriaIcons

/** The six tabs: Dialer · History · Contacts · Voicemail · Messages · Settings. */
enum class AriaTab(
    val route: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int,
) {
    Dialer("dialer", R.string.ui_tab_dialer, AriaIcons.Dialer, AriaIcons.DialerFill),
    History("history", R.string.ui_tab_history, AriaIcons.History, AriaIcons.HistoryFill),
    Contacts("contacts", R.string.ui_tab_contacts, AriaIcons.Contacts, AriaIcons.ContactsFill),
    Voicemail("voicemail", R.string.ui_tab_voicemail, AriaIcons.Voicemail, AriaIcons.VoicemailFill),
    Messages("messages", R.string.ui_tab_messages, AriaIcons.Messages, AriaIcons.MessagesFill),
    Settings("settings", R.string.ui_tab_settings, AriaIcons.Settings, AriaIcons.SettingsFill);

    companion object {
        /** The tab a route belongs to; sub-screens of Settings keep Settings selected. */
        fun forRoute(route: String?): AriaTab? =
            entries.firstOrNull { it.route == route }
                ?: if (route != null && route.startsWith("messages/")) Messages
                else if (route != null) Settings.takeIf { route !in topLevelRoutes } else null

        /** Both phone and tablet use the same set of destinations. */
        internal fun visible(showVoicemail: Boolean, showMessages: Boolean) = entries.filter {
            when (it) {
                Voicemail -> showVoicemail
                Messages -> showMessages
                else -> true
            }
        }

        private val topLevelRoutes = entries.map { it.route }.toSet()
    }
}

/**
 * The signed-in shell: an Expressive navigation bar (a rail on wide
 * screens) with an unread badge on Voicemail, the app snackbar host, and
 * edge-to-edge insets. [content] gets the padding for the navigation bar;
 * each screen handles the status bar with its own top bar.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AriaShell(
    currentRoute: String?,
    onSelectTab: (AriaTab) -> Unit,
    modifier: Modifier = Modifier,
    voicemailUnread: Int = 0,
    messagesUnread: Int = 0,
    showVoicemail: Boolean = true,
    showMessages: Boolean = true,
    /** False on a full-screen route (a conversation), which brings its own composer above the keyboard. */
    showNavigation: Boolean = true,
    content: @Composable (PaddingValues) -> Unit,
) {
    val selected = AriaTab.forRoute(currentRoute)
    val tabs = AriaTab.visible(showVoicemail, showMessages)
    val snackbar = LocalSnackbarHostState.current
    Box(modifier.fillMaxSize()) {
        val wide = isWideWindow()
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                if (showNavigation) WideNavigationRail(
                    colors = androidx.compose.material3.WideNavigationRailDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    tabs.forEach { tab ->
                        WideNavigationRailItem(
                            selected = tab == selected,
                            onClick = { onSelectTab(tab) },
                            icon = { TabIcon(tab, tab == selected, voicemailUnread, messagesUnread) },
                            label = { TabLabel(tab) },
                            railExpanded = false,
                            colors = WideNavigationRailItemDefaults.colors(),
                        )
                    }
                }
                Scaffold(
                    snackbarHost = { AriaSnackbarHost(snackbar) },
                    containerColor = MaterialTheme.colorScheme.background,
                    contentWindowInsets = WindowInsets(0),
                ) { padding ->
                    Box(Modifier.padding(padding).consumeWindowInsets(padding)) { content(PaddingValues()) }
                }
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0),
                snackbarHost = { AriaSnackbarHost(snackbar) },
                bottomBar = {
                    if (showNavigation) ShortNavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        tabs.forEach { tab ->
                            ShortNavigationBarItem(
                                selected = tab == selected,
                                onClick = { onSelectTab(tab) },
                                icon = { TabIcon(tab, tab == selected, voicemailUnread, messagesUnread) },
                                label = { TabLabel(tab) },
                                colors = ShortNavigationBarItemDefaults.colors(
                                    selectedIndicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    selectedTextColorTopIconPosition = MaterialTheme.colorScheme.onSurface,
                                ),
                            )
                        }
                    }
                },
            ) { padding ->
                Box(Modifier.fillMaxSize()) { content(padding) }
            }
        }
    }
}

@Composable
private fun TabIcon(tab: AriaTab, selected: Boolean, voicemailUnread: Int, messagesUnread: Int) {
    // Filled when selected: a short cross-fade, the Expressive label/indicator motion does the rest.
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val icon = @Composable {
        AnimatedContent(
            targetState = selected,
            transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) },
            label = "tabIcon",
        ) { isSelected ->
            AriaIcon(if (isSelected) tab.selectedIcon else tab.icon, contentDescription = null)
        }
    }
    if (tab == AriaTab.Voicemail && voicemailUnread > 0) {
        val badgeDescription = pluralStringResource(R.plurals.ui_voicemail_unread, voicemailUnread, voicemailUnread)
        BadgedBox(
            badge = {
                Badge(Modifier.semantics { contentDescription = badgeDescription }) {
                    Text(if (voicemailUnread > 99) "99+" else voicemailUnread.toString())
                }
            },
        ) { icon() }
    } else if (tab == AriaTab.Messages && messagesUnread > 0) {
        val badgeDescription = stringResource(R.string.messages_unread_marker)
        BadgedBox(
            badge = {
                Badge(Modifier.semantics { contentDescription = badgeDescription }) {
                    Text(if (messagesUnread > 99) "99+" else messagesUnread.toString())
                }
            },
        ) { icon() }
    } else {
        icon()
    }
}

/** Tab labels shrink to fit at large font scales instead of clipping. */
@Composable
private fun TabLabel(tab: AriaTab) {
    val style = MaterialTheme.typography.labelMedium
    // Six labels share the width: grow with the font scale only so far, then shrink to fit.
    com.solutions5060.aria.ui.components.CappedFontScale(max = 1.3f) {
        Text(
            stringResource(tab.label),
            // Leave a gutter even when adjacent labels both fill their cells.
            modifier = Modifier.padding(horizontal = 3.dp),
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize),
        )
    }
}
