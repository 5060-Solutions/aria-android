package com.solutions5060.aria.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.AppLanguage
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.R
import com.solutions5060.aria.ui.components.AriaButton
import com.solutions5060.aria.ui.components.AriaButtonStyle
import com.solutions5060.aria.ui.components.AriaListItem
import com.solutions5060.aria.ui.components.AriaSwitchRow
import com.solutions5060.aria.watch.WatchInstall
import com.solutions5060.aria.watch.WatchPairError
import com.solutions5060.aria.watch.WatchPairing
import com.solutions5060.aria.watch.WatchPresence
import com.solutions5060.aria.watch.WatchSettingsStatus
import com.solutions5060.aria.watch.WatchSetupRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object WatchSectionTags {
    const val STATUS = "watch.status"
    const val ACTION = "watch.action"
    const val AUTO_SETUP = "watch.autoSetup"
}

/** What the Watch group shows, and whether watches are set up automatically. */
class WatchSettingsState(val status: WatchSettingsStatus, val autoSetup: Boolean)

/**
 * Follows the process-wide pairing controller and the connected watches. The
 * Watch group always shows, so a missing watch or a missing app is said, not hidden.
 */
@Composable
fun rememberWatchSettingsState(signedIn: Boolean): WatchSettingsState {
    val context = LocalContext.current
    val controller = remember { WatchPairing.controller(context) }
    val setting = remember { WatchPairing.autoSetupSetting(context) }
    val status by controller.status.collectAsState()
    val watches by WatchPresence.watches.collectAsState()
    val connected by WatchPresence.connected.collectAsState()
    val autoSetup by setting.enabled.collectAsState()
    LaunchedEffect(Unit) { controller.refresh() }
    DisposableEffect(Unit) { onDispose(WatchPresence.listen(context)) }
    return WatchSettingsState(WatchSetupRules.settings(watches, connected, status, signedIn), autoSetup)
}

/** The watch's state and its action, wired to pairing in the app scope. */
@Composable
fun WatchSettingsRow(status: WatchSettingsStatus) {
    val context = LocalContext.current
    WatchSection(
        status = status,
        onInstall = { nodeId -> AppScope.scope.launch { installOnWatch(context.applicationContext, nodeId) } },
        // The app scope, so leaving Settings does not abandon a pairing in progress.
        onSetUp = { nodeId -> AppScope.scope.launch { WatchPairing.pairAndReport(context.applicationContext, nodeId) } },
        onRemove = { AppScope.scope.launch { WatchPairing.unpairByUser(context.applicationContext) } },
    )
}

/** "Set up watches automatically". */
@Composable
fun WatchAutoSetupRow(enabled: Boolean) {
    val context = LocalContext.current
    WatchAutoSetupSwitch(
        enabled = enabled,
        onChange = { on ->
            WatchPairing.autoSetupSetting(context).set(on)
            // Turned on with a watch already connected: set it up now, not at the next change.
            if (on) {
                val app = context.applicationContext
                AppScope.scope.launch { WatchPairing.autoSetup(app).onWatches(WatchPresence.watches.value) }
            }
        },
    )
}

@Composable
fun WatchAutoSetupSwitch(enabled: Boolean, onChange: (Boolean) -> Unit) {
    AriaSwitchRow(
        headline = stringResource(R.string.ui_settings_watch_auto),
        supporting = stringResource(R.string.ui_settings_watch_auto_desc),
        checked = enabled,
        onCheckedChange = onChange,
        modifier = Modifier.testTag(WatchSectionTags.AUTO_SETUP),
    )
}

/** One row: what the watch is doing and the one thing to do next. */
@Composable
fun WatchSection(
    status: WatchSettingsStatus,
    onInstall: (nodeId: String) -> Unit,
    onSetUp: (nodeId: String) -> Unit,
    onRemove: () -> Unit,
) {
    val generic = stringResource(R.string.ui_settings_watch_generic_name)
    fun nameOf(name: String) = name.ifBlank { generic }
    val headline: String
    val supporting: String?
    var action: Pair<String, () -> Unit>? = null
    var busy = false
    when (status) {
        WatchSettingsStatus.NoWatch -> {
            headline = stringResource(R.string.ui_settings_watch_none)
            supporting = stringResource(R.string.ui_settings_watch_none_hint)
        }
        is WatchSettingsStatus.NotInstalled -> {
            headline = stringResource(R.string.ui_settings_watch_connected, nameOf(status.watch.displayName))
            supporting = stringResource(R.string.ui_settings_watch_not_installed)
            action = stringResource(R.string.ui_settings_watch_install) to { onInstall(status.watch.id) }
        }
        is WatchSettingsStatus.SignInFirst -> {
            headline = stringResource(R.string.ui_settings_watch_ready, nameOf(status.watch.displayName))
            supporting = stringResource(R.string.ui_settings_watch_sign_in_first)
        }
        is WatchSettingsStatus.Ready -> {
            headline = stringResource(R.string.ui_settings_watch_ready, nameOf(status.watch.displayName))
            supporting = stringResource(status.error?.let { watchFailureText(it) } ?: R.string.ui_settings_watch_ready_hint)
            action = stringResource(if (status.error != null) R.string.watch_setup_try_again else R.string.watch_setup_set_up) to
                { onSetUp(status.watch.id) }
        }
        WatchSettingsStatus.SettingUp -> {
            headline = stringResource(R.string.ui_settings_watch_pairing)
            supporting = null
            busy = true
        }
        is WatchSettingsStatus.Paired -> {
            headline = stringResource(R.string.ui_settings_watch_paired_with, nameOf(status.watchName))
            supporting = stringResource(R.string.ui_settings_watch_paired_hint)
            action = stringResource(R.string.ui_settings_watch_remove) to onRemove
        }
    }
    AriaListItem(
        headline = headline,
        supporting = supporting,
        modifier = Modifier.testTag(WatchSectionTags.STATUS),
        trailing = when {
            busy -> {
                { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
            }
            action != null -> {
                val (label, onClick) = action
                {
                    AriaButton(
                        text = label,
                        onClick = onClick,
                        style = if (status is WatchSettingsStatus.Paired) AriaButtonStyle.Standard else AriaButtonStyle.Prominent,
                        modifier = Modifier.testTag(WatchSectionTags.ACTION),
                    )
                }
            }
            else -> null
        },
    )
}

/** Opens Aria's Play Store page on the watch, and says where to look. */
internal suspend fun installOnWatch(context: Context, nodeId: String) {
    val opened = WatchInstall.openPlayStore(context, nodeId)
    val text = AppLanguage.localized(context)
    val message = text.getString(if (opened) R.string.watch_install_sent else R.string.ui_settings_watch_failed_network)
    withContext(Dispatchers.Main) { Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show() }
}

internal fun watchFailureText(error: WatchPairError?): Int = when (error) {
    WatchPairError.PLATFORM_UNSUPPORTED -> R.string.ui_settings_watch_failed_platform
    WatchPairError.SIGN_IN_FAILED, WatchPairError.REJECTED -> R.string.ui_settings_watch_failed_sign_in
    WatchPairError.PUSH_UNAVAILABLE -> R.string.ui_settings_watch_failed_push
    WatchPairError.NETWORK, null -> R.string.ui_settings_watch_failed_network
}
