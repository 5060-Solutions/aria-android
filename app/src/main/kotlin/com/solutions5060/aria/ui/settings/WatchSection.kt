package com.solutions5060.aria.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.solutions5060.aria.AppLanguage
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.R
import com.solutions5060.aria.security.AppLock
import com.solutions5060.aria.ui.components.AriaButton
import com.solutions5060.aria.ui.components.AriaButtonStyle
import com.solutions5060.aria.ui.components.AriaListItem
import com.solutions5060.aria.ui.components.AriaSwitchRow
import com.solutions5060.aria.ui.theme.Spacing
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
    const val RECONNECT = "watch.reconnect"
    const val CONFIRM = "watch.confirm"
    const val REFRESH = "watch.refresh"
    const val AUTO_SETUP = "watch.autoSetup"
}

/** What the Watch group shows, and whether watches are set up automatically. */
class WatchSettingsState(val status: WatchSettingsStatus, val autoSetup: Boolean, val checking: Boolean)

/** Discover again on resume, including when the user returns from Play or a phone unlock. */
@Composable
internal fun ListenForWatches() {
    val app = LocalContext.current.applicationContext
    LifecycleResumeEffect(app) {
        val stop = WatchPresence.listen(app)
        onPauseOrDispose { stop() }
    }
}

/** A manual setup can unlock Aria. Once approved it survives leaving this screen. */
@Composable
internal fun rememberWatchSetupAction(): (String) -> Unit {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    return { nodeId ->
        scope.launch {
            val lock = AppLock.get(app)
            if (lock.mayShareAccount() || lock.unlock()) {
                AppScope.scope.launch { WatchPairing.setupOffer(app).setUp(nodeId) }
            }
        }
    }
}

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
    val snapshot by WatchPresence.snapshot.collectAsState()
    val autoSetup by setting.enabled.collectAsState()
    ListenForWatches()
    return WatchSettingsState(
        WatchSetupRules.settings(
            snapshot.watches, snapshot.connected, status,
            signedIn = signedIn, pairedNodeId = controller.pairedNodeId, unavailable = snapshot.unavailable,
        ),
        autoSetup,
        snapshot.checking,
    )
}

/** The watch's state and actions, wired to pairing in the app scope. */
@Composable
fun WatchSettingsRow(state: WatchSettingsState) {
    val app = LocalContext.current.applicationContext
    WatchSection(
        status = state.status,
        onInstall = { nodeId -> AppScope.scope.launch { installOnWatch(app, nodeId) } },
        onSetUp = rememberWatchSetupAction(),
        onRemove = { AppScope.scope.launch { WatchPairing.unpairByUser(app) } },
        onRefresh = { AppScope.scope.launch { WatchPresence.refresh(app) } },
        checking = state.checking,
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

/** Keep the account and watch name visible at large text sizes. Buttons can wrap below. */
@Composable
fun WatchSection(
    status: WatchSettingsStatus,
    onInstall: (nodeId: String) -> Unit,
    onSetUp: (nodeId: String) -> Unit,
    onRemove: () -> Unit,
    onRefresh: () -> Unit,
    checking: Boolean = false,
) {
    val generic = stringResource(R.string.ui_settings_watch_generic_name)
    fun nameOf(name: String) = name.ifBlank { generic }
    val headline: String
    val supporting: String?
    var action: Pair<String, () -> Unit>? = null
    var busy = false
    var refresh = false
    val paired = status as? WatchSettingsStatus.Paired
    var confirming by remember(paired?.reconnect?.id) { mutableStateOf(false) }
    when (status) {
        WatchSettingsStatus.Unavailable -> {
            headline = stringResource(R.string.watch_discovery_error)
            supporting = stringResource(R.string.watch_discovery_retry)
            refresh = true
        }
        WatchSettingsStatus.NoWatch -> {
            headline = stringResource(R.string.ui_settings_watch_none)
            supporting = stringResource(R.string.ui_settings_watch_none_hint)
            refresh = true
        }
        is WatchSettingsStatus.NotInstalled -> {
            headline = stringResource(R.string.ui_settings_watch_connected, nameOf(status.watch.displayName))
            supporting = stringResource(R.string.ui_settings_watch_not_installed)
            action = stringResource(R.string.ui_settings_watch_install) to { onInstall(status.watch.id) }
            refresh = true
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
            headline = stringResource(
                if (status.install != null) R.string.ui_settings_watch_connected else R.string.ui_settings_watch_paired_with,
                nameOf(status.watchName),
            )
            supporting = stringResource(
                when {
                    status.error != null -> watchFailureText(status.error)
                    status.install != null -> R.string.ui_settings_watch_not_installed
                    status.reconnect != null -> R.string.ui_settings_watch_paired_hint
                    else -> R.string.watch_paired_reconnect
                },
            )
            refresh = status.reconnect == null
            action = stringResource(R.string.ui_settings_watch_remove) to onRemove
        }
    }
    AriaListItem(
        headline = headline,
        supporting = supporting,
        modifier = Modifier.testTag(WatchSectionTags.STATUS),
        trailing = if (busy) {
            { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
        } else null,
        below = if (action != null || refresh) {
            {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm).padding(bottom = Spacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs, androidx.compose.ui.Alignment.End),
                ) {
                    if (refresh) {
                        AriaButton(
                            text = stringResource(R.string.ui_refresh),
                            onClick = onRefresh,
                            style = AriaButtonStyle.Plain,
                            loading = checking,
                            modifier = Modifier.testTag(WatchSectionTags.REFRESH),
                        )
                    }
                    action?.let { (label, onClick) ->
                        AriaButton(
                            text = label,
                            onClick = onClick,
                            style = if (paired != null) AriaButtonStyle.Plain else AriaButtonStyle.Prominent,
                            modifier = Modifier.testTag(WatchSectionTags.ACTION),
                        )
                    }
                    if (paired != null && (paired.reconnect != null || paired.install != null)) {
                        val install = paired.install
                        AriaButton(
                            text = stringResource(if (install != null) R.string.ui_settings_watch_install else R.string.watch_set_up_again),
                            onClick = { if (install != null) onInstall(install.id) else confirming = true },
                            style = AriaButtonStyle.Standard,
                            modifier = Modifier.testTag(WatchSectionTags.RECONNECT),
                        )
                    }
                }
            }
        } else null,
    )
    val watch = paired?.reconnect
    if (confirming && watch != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.watch_reconnect_title, nameOf(watch.displayName))) },
            text = { Text(stringResource(R.string.watch_reconnect_explain)) },
            confirmButton = {
                AriaButton(
                    text = stringResource(R.string.watch_setup_set_up),
                    onClick = { confirming = false; onSetUp(watch.id) },
                    modifier = Modifier.testTag(WatchSectionTags.CONFIRM),
                )
            },
            dismissButton = {
                AriaButton(
                    text = stringResource(R.string.action_cancel),
                    style = AriaButtonStyle.Plain,
                    onClick = { confirming = false },
                )
            },
        )
    }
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
