package com.solutions5060.aria.ui.settings

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.launch

/** The "Watch" row for the live app: reads the process-wide pairing controller. */
@Composable
fun WatchSettingsRow() {
    val context = LocalContext.current
    val controller = remember { WatchPairing.controller(context) }
    val status by controller.status.collectAsState()
    LaunchedEffect(Unit) { controller.refresh() }
    WatchSection(
        status = status,
        onToggle = { on ->
            // The app scope, so leaving Settings does not abandon a pairing in progress.
            AppScope.scope.launch {
                if (on) {
                    controller.pair()
                    // Paired just now: the watch is connected, so tell the PBX.
                    if (controller.status.value is WatchPairingStatus.Paired) {
                        WatchPairing.connectedSync(context).onLink(true)
                    }
                } else {
                    controller.unpair()
                }
            }
        },
    )
}

/** One switch, "Add this watch". Hidden when no watch with Aria is connected and none is paired. */
@Composable
fun WatchSection(status: WatchPairingStatus, onToggle: (Boolean) -> Unit) {
    if (status == WatchPairingStatus.NoWatch) return
    val supporting = when (status) {
        WatchPairingStatus.Pairing -> stringResource(R.string.ui_settings_watch_pairing)
        is WatchPairingStatus.Paired -> stringResource(R.string.ui_settings_watch_paired, status.watchName)
        is WatchPairingStatus.Failed -> stringResource(failureText(status.error))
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

private fun failureText(error: WatchPairError?): Int = when (error) {
    WatchPairError.PLATFORM_UNSUPPORTED -> R.string.ui_settings_watch_failed_platform
    WatchPairError.SIGN_IN_FAILED, WatchPairError.REJECTED -> R.string.ui_settings_watch_failed_sign_in
    WatchPairError.PUSH_UNAVAILABLE -> R.string.ui_settings_watch_failed_push
    WatchPairError.NETWORK, null -> R.string.ui_settings_watch_failed_network
}
