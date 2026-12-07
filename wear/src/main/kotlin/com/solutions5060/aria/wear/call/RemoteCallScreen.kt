package com.solutions5060.aria.wear.call

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.originate.OriginateError
import com.solutions5060.aria.originate.OriginateState
import com.solutions5060.aria.originate.OriginateStatus
import com.solutions5060.aria.wear.R
import kotlinx.coroutines.delay

private const val CONNECTED_SHOWN_MS = 3_000L

/** A call being placed from another device. [onTryWatch] is null when the watch cannot take the call. */
@Composable
fun RemoteCallScreen(
    state: OriginateState,
    onTryWatch: (() -> Unit)?,
    onDone: () -> Unit,
    /** Back to the picker for the same number; null for an emergency number. */
    onChooseAnother: (() -> Unit)? = null,
) {
    LaunchedEffect(state is OriginateState.Connected) {
        if (state is OriginateState.Connected) {
            delay(CONNECTED_SHOWN_MS)
            onDone()
        }
    }
    Box(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                is OriginateState.Progress -> {
                    val text = if (state.status == OriginateStatus.RINGING) {
                        stringResource(R.string.wear_remote_ringing, state.device.label)
                    } else {
                        stringResource(R.string.wear_remote_calling, state.device.label)
                    }
                    Message(text)
                }
                is OriginateState.Connected -> Message(stringResource(R.string.wear_remote_connected, state.device.label))
                is OriginateState.Failed -> {
                    Message(originateErrorText(state.error, state.detail))
                    if (onTryWatch != null) {
                        Button(onClick = onTryWatch, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.wear_try_on_watch), textAlign = TextAlign.Center)
                        }
                    }
                    if (onChooseAnother != null) {
                        FilledTonalButton(onClick = onChooseAnother, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.wear_choose_another), textAlign = TextAlign.Center)
                        }
                    }
                }
                else -> CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
}

/**
 * An emergency number is never placed from the watch's VoIP line or through the PBX. It goes to the
 * watch's own dialer when it has one; otherwise this screen says to use a phone.
 */
@Composable
fun EmergencyDialScreen(destination: String, onDialerOpened: () -> Unit) {
    val context = LocalContext.current
    val intent = remember(destination) { WatchEmergency.dialIntent(context, destination) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(intent) {
        if (intent == null) return@LaunchedEffect
        try {
            context.startActivity(intent)
            onDialerOpened()
        } catch (_: ActivityNotFoundException) {
            failed = true
        } catch (_: SecurityException) {
            failed = true
        }
    }
    if (intent == null || failed) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Message(stringResource(R.string.wear_emergency_use_phone))
        }
    }
}

@Composable
internal fun originateErrorText(error: OriginateError, detail: String?): String {
    val text = when (error) {
        OriginateError.MALFORMED -> stringResource(R.string.wear_err_malformed)
        OriginateError.NO_EXTENSION -> stringResource(R.string.wear_err_no_extension)
        OriginateError.NOT_YOUR_DEVICE -> stringResource(R.string.wear_err_not_your_device)
        OriginateError.DEVICE_OFFLINE -> stringResource(R.string.wear_err_device_offline)
        OriginateError.CALLING_RULES -> stringResource(R.string.wear_err_rules)
        OriginateError.EMERGENCY -> stringResource(R.string.wear_err_emergency)
        OriginateError.LIMITS -> stringResource(R.string.wear_err_limits)
        OriginateError.STATUS_UNAVAILABLE -> stringResource(R.string.wear_err_status)
        OriginateError.CALL_FAILED -> stringResource(R.string.wear_err_failed)
        OriginateError.EXPIRED -> stringResource(R.string.wear_err_expired)
        OriginateError.NETWORK -> stringResource(R.string.wear_err_network)
    }
    return if (error == OriginateError.CALL_FAILED && !detail.isNullOrBlank()) "$text\n$detail" else text
}
