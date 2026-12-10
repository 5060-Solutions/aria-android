package com.solutions5060.aria.ui.settings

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.R
import com.solutions5060.aria.ui.components.AriaSwitchRow
import com.solutions5060.aria.watch.WatchPairError
import com.solutions5060.aria.watch.WatchPairing
import com.solutions5060.aria.watch.WatchPairingStatus
import com.solutions5060.aria.watch.WatchPresence
import com.solutions5060.aria.watch.WatchSetupRules
import kotlinx.coroutines.launch

/** The live pairing state, and whether Settings shows its Watch group at all. */
class WatchSettingsState(val shown: Boolean, val status: WatchPairingStatus)

/**
 * Follows the process-wide pairing controller and the connected watches. The
 * Watch group shows only while a watch with Aria is connected, a watch is
 * paired, or one is being set up ([WatchSetupRules.showSettings]).
 */
@Composable
fun rememberWatchSettingsState(): WatchSettingsState {
    val context = LocalContext.current
    val controller = remember { WatchPairing.controller(context) }
    val status by controller.status.collectAsState()
    val watches by WatchPresence.watches.collectAsState()
    LaunchedEffect(Unit) { controller.refresh() }
    DisposableEffect(Unit) { onDispose(WatchPresence.listen(context)) }
    return WatchSettingsState(WatchSetupRules.showSettings(watches, status), status)
}

/** "Add this watch", wired to pairing in the app scope. */
@Composable
fun WatchSettingsRow(status: WatchPairingStatus) {
    val context = LocalContext.current
    WatchSection(
        status = status,
        onToggle = { on ->
            // The app scope, so leaving Settings does not abandon a pairing in progress.
            AppScope.scope.launch {
                if (on) WatchPairing.pairAndReport(context, null) else WatchPairing.unpairByUser(context)
            }
        },
    )
}

/** One switch, "Add this watch". Whether to show it at all is [WatchSetupRules.showSettings]. */
@Composable
fun WatchSection(status: WatchPairingStatus, onToggle: (Boolean) -> Unit) {
    val supporting = when (status) {
        WatchPairingStatus.Pairing -> stringResource(R.string.ui_settings_watch_pairing)
        is WatchPairingStatus.Paired -> stringResource(R.string.ui_settings_watch_paired, status.watchName)
        is WatchPairingStatus.Failed -> stringResource(watchFailureText(status.error))
        else -> null
    }
    AriaSwitchRow(
        headline = stringResource(R.string.ui_settings_watch_add),
        supporting = supporting,
        checked = status == WatchPairingStatus.Pairing || status is WatchPairingStatus.Paired,
        enabled = status != WatchPairingStatus.Pairing,
        onCheckedChange = onToggle,
        leading = if (status == WatchPairingStatus.Pairing) {
            { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
        } else {
            null
        },
    )
}

internal fun watchFailureText(error: WatchPairError?): Int = when (error) {
    WatchPairError.PLATFORM_UNSUPPORTED -> R.string.ui_settings_watch_failed_platform
    WatchPairError.SIGN_IN_FAILED, WatchPairError.REJECTED -> R.string.ui_settings_watch_failed_sign_in
    WatchPairError.PUSH_UNAVAILABLE -> R.string.ui_settings_watch_failed_push
    WatchPairError.NETWORK, null -> R.string.ui_settings_watch_failed_network
}
