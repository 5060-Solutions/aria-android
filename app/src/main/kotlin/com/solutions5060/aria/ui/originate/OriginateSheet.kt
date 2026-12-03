package com.solutions5060.aria.ui.originate

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.solutions5060.aria.R
import com.solutions5060.aria.originate.OriginateError
import com.solutions5060.aria.originate.OriginateHint
import com.solutions5060.aria.originate.OriginateState
import com.solutions5060.aria.originate.OriginateStatus
import com.solutions5060.aria.ui.call.CallSheet
import com.solutions5060.aria.ui.components.AriaButton
import com.solutions5060.aria.ui.components.AriaButtonStyle
import com.solutions5060.aria.ui.components.AriaListItem
import com.solutions5060.aria.ui.components.RowIcon
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.Spacing

object OriginateTags {
    const val DEVICE_PREFIX = "originate_device_"
    const val ERROR = "originate_error"
}

/** The words for each way a call from another device can fail. */
@StringRes
internal fun originateErrorText(error: OriginateError): Int = when (error) {
    OriginateError.MALFORMED -> R.string.originate_err_malformed
    OriginateError.NO_EXTENSION -> R.string.originate_err_no_extension
    OriginateError.NOT_YOUR_DEVICE -> R.string.originate_err_not_your_device
    OriginateError.DEVICE_OFFLINE -> R.string.originate_err_device_offline
    OriginateError.CALLING_RULES -> R.string.originate_err_rules
    OriginateError.EMERGENCY -> R.string.originate_err_emergency
    OriginateError.LIMITS -> R.string.originate_err_limits
    OriginateError.STATUS_UNAVAILABLE -> R.string.originate_err_status
    OriginateError.CALL_FAILED -> R.string.originate_err_failed
    OriginateError.EXPIRED -> R.string.originate_err_expired
    OriginateError.NETWORK -> R.string.originate_err_network
}

/**
 * "Call from another device": pick one of the user's devices that can place
 * calls, then follow the PBX ringing it and dialing [destination]. The call
 * itself is on that device.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OriginateSheet(destination: String, onDismiss: () -> Unit, vm: OriginateViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    DisposableEffect(Unit) { onDispose { vm.close() } }
    CallSheet(title = stringResource(R.string.originate_sheet_title, destination), onDismiss = onDismiss) {
        when (val s = state) {
            OriginateState.Idle, OriginateState.Loading -> Text(
                stringResource(R.string.move_loading),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            is OriginateState.Choosing -> if (s.devices.isEmpty()) {
                Text(
                    stringResource(R.string.originate_no_devices),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.rowGap)) {
                    s.devices.forEach { device ->
                        AriaListItem(
                            headline = device.label,
                            leading = { RowIcon(AriaIcons.Call) },
                            onClick = { vm.start(destination, device) },
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.testTag(OriginateTags.DEVICE_PREFIX + device.registrationId),
                        )
                    }
                }
            }
            is OriginateState.Progress -> {
                Text(
                    if (OriginateHint.answerOnPhone(s.device, s.status) && s.status != null) {
                        stringResource(R.string.originate_answer_on_phone)
                    } else {
                        stringResource(
                            if (s.status == OriginateStatus.RINGING) R.string.originate_ringing_device else R.string.originate_contacting_device,
                            s.device.label,
                        )
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                AriaButton(stringResource(R.string.originate_close), onClick = onDismiss, style = AriaButtonStyle.Plain)
            }
            is OriginateState.Connected -> {
                Text(stringResource(R.string.originate_connected, s.device.label), style = MaterialTheme.typography.bodyLarge)
                AriaButton(stringResource(R.string.originate_close), onClick = onDismiss, style = AriaButtonStyle.Standard)
            }
            is OriginateState.Failed -> {
                Text(
                    stringResource(originateErrorText(s.error)),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag(OriginateTags.ERROR),
                )
                s.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                // An emergency number or a calling-rules refusal will not change by trying another device.
                if (s.error != OriginateError.EMERGENCY && s.error != OriginateError.CALLING_RULES && s.error != OriginateError.MALFORMED) {
                    AriaButton(stringResource(R.string.originate_try_again), onClick = vm::back, style = AriaButtonStyle.Standard)
                }
                AriaButton(stringResource(R.string.originate_close), onClick = onDismiss, style = AriaButtonStyle.Plain)
            }
        }
    }
}
