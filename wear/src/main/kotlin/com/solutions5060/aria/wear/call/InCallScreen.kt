package com.solutions5060.aria.wear.call

import android.media.AudioManager
import android.os.SystemClock
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/** Crown or bezel travel, in pixels, for one volume step. */
private const val ROTARY_STEP_PX = 48f

private enum class Pane { CONTROLS, KEYPAD, MOVE }

/**
 * The call after it is answered or dialed: who, how long, Mute, Hold, Keypad,
 * Move and End on one screen; the crown or bezel sets the volume. Once over,
 * it says why, and after a failure offers the user's other devices.
 */
@Composable
fun InCallScreen(
    call: WatchCall,
    offer: WatchCallEffect.OfferOtherMode?,
    movedTo: String?,
    connecting: Boolean,
    onTalkElsewhere: (destination: String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var rotary by remember { mutableFloatStateOf(0f) }
    var pane by remember(call.key) { mutableStateOf(Pane.CONTROLS) }
    LaunchedEffect(pane, call.isLive) { runCatching { focus.requestFocus() } }
    val modifier = Modifier
        .fillMaxSize()
        .onRotaryScrollEvent { event ->
            if (!call.isLive) return@onRotaryScrollEvent false
            rotary += event.verticalScrollPixels
            if (abs(rotary) >= ROTARY_STEP_PX) {
                val direction = if (rotary > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                WatchCallManager.adjustVolume(context, direction)
                rotary = 0f
            }
            true
        }
        .focusRequester(focus)
        .focusable()
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            !call.isLive && !(connecting && call.originate != null) ->
                EndedPane(call, offer, movedTo, onTalkElsewhere, onClose)
            pane == Pane.KEYPAD -> DtmfPane(onDone = { pane = Pane.CONTROLS })
            pane == Pane.MOVE -> MovePane(onDone = { pane = Pane.CONTROLS })
            else -> ControlsPane(call, connecting, onKeypad = { pane = Pane.KEYPAD }, onMove = { pane = Pane.MOVE })
        }
    }
}

@Composable
private fun ControlsPane(call: WatchCall, connecting: Boolean, onKeypad: () -> Unit, onMove: () -> Unit) {
    val context = LocalContext.current
    val answered = call.connectedAtElapsed != null && call.isLive
    val active = call.phase == WatchCallPhase.Active
    Column(
        Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = IncomingCallNotification.title(context, call),
            style = MaterialTheme.typography.titleSmall,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = statusText(call, connecting),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Control(
                label = stringResource(if (call.muted) R.string.wear_unmute else R.string.wear_mute),
                enabled = answered,
                onClick = { WatchCallManager.setMuted(!call.muted) },
            )
            Control(
                label = stringResource(if (call.phase == WatchCallPhase.Held) R.string.wear_resume else R.string.wear_hold),
                enabled = answered,
                onClick = { WatchCallManager.setHold(call.phase != WatchCallPhase.Held) },
            )
        }
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Control(label = stringResource(R.string.wear_keypad), enabled = active, onClick = onKeypad)
            // Move only for an answered call (and never for the originate leg, which carries no audio).
            Control(label = stringResource(R.string.wear_move), enabled = answered && call.originate == null, onClick = onMove)
        }
        Button(
            onClick = WatchCallManager::hangup,
            modifier = Modifier.fillMaxWidth().weight(1f),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
        ) {
            Text(stringResource(R.string.wear_end), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Control(label: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, enabled = enabled, modifier = Modifier.weight(1f).fillMaxHeight()) {
        Text(
            label,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun statusText(call: WatchCall, connecting: Boolean): String {
    val connectedAt = call.connectedAtElapsed
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(connectedAt) {
        while (connectedAt != null) {
            now = SystemClock.elapsedRealtime()
            delay(1_000L)
        }
    }
    return when {
        call.originate != null && connecting -> stringResource(R.string.wear_connecting)
        call.phase == WatchCallPhase.Held -> stringResource(R.string.wear_on_hold)
        call.phase == WatchCallPhase.Dialing -> stringResource(R.string.wear_calling)
        connectedAt == null -> stringResource(R.string.wear_connecting)
        else -> elapsed((now - connectedAt).coerceAtLeast(0L) / 1_000L)
    }
}

private fun elapsed(seconds: Long): String {
    val h = seconds / 3_600
    val m = (seconds % 3_600) / 60
    val s = seconds % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
}

/** DTMF while in a call: a 4x3 grid that fits without scrolling. */
@Composable
private fun DtmfPane(onDone: () -> Unit) {
    var sent by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 10.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = sent,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
        )
        for (row in listOf("123", "456", "789", "*0#")) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (digit in row) {
                    FilledTonalButton(
                        onClick = {
                            sent = (sent + digit).takeLast(16)
                            WatchCallManager.sendDtmf(digit)
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    ) {
                        Text(digit.toString(), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    }
                }
            }
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth().weight(1f)) {
            Text(stringResource(R.string.wear_done), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

/** Move: the user's other online devices, then what happened. */
@Composable
private fun MovePane(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var targets by remember { mutableStateOf<List<MoveDevice>?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<MoveOutcome?>(null) }
    LaunchedEffect(Unit) {
        targets = try {
            WatchCallManager.moveTargets(context)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
            emptyList()
        }
    }
    val listState = rememberScalingLazyListState()
    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Text(stringResource(R.string.wear_move), style = MaterialTheme.typography.titleMedium)
            }
            val list = targets
            when {
                moving -> item {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.wear_moving), style = MaterialTheme.typography.bodySmall)
                    }
                }
                outcome != null -> item {
                    Text(
                        moveOutcomeText(outcome!!),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                }
                list == null -> item { CircularProgressIndicator() }
                loadFailed -> item {
                    Text(stringResource(R.string.wear_err_network), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
                list.isEmpty() -> item {
                    Text(stringResource(R.string.wear_move_none), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
                else -> items(list) { device ->
                    Button(
                        onClick = {
                            moving = true
                            scope.launch {
                                outcome = WatchCallManager.move(context, device)
                                moving = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(device.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (!moving) {
                item {
                    FilledTonalButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.wear_cancel), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun moveOutcomeText(outcome: MoveOutcome): String = when (outcome) {
    is MoveOutcome.Moved -> stringResource(R.string.wear_moved_to, outcome.label)
    MoveOutcome.NotMovable -> stringResource(R.string.wear_move_not_movable)
    MoveOutcome.TargetUnavailable -> stringResource(R.string.wear_move_target_unavailable)
    is MoveOutcome.Failed -> outcome.detail?.takeIf { it.isNotBlank() } ?: stringResource(R.string.wear_move_failed)
    MoveOutcome.NotFound -> stringResource(R.string.wear_move_failed)
}

@Composable
private fun EndedPane(
    call: WatchCall,
    offer: WatchCallEffect.OfferOtherMode?,
    movedTo: String?,
    onTalkElsewhere: (String) -> Unit,
    onClose: () -> Unit,
) {
    val reason = (call.phase as? WatchCallPhase.Ended)?.reason
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = PhoneFormat.display(call.originate?.to ?: call.remote),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (reason != null) {
            Text(
                text = endedText(reason, movedTo, call.originate?.to),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (offer != null) {
            Text(
                text = stringResource(R.string.wear_offer_other_mode),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Button(onClick = { onTalkElsewhere(offer.destination) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.wear_choose_another), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
            FilledTonalButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.wear_cancel), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun endedText(reason: WatchEndReason, movedTo: String?, originateTo: String? = null): String = when (reason) {
    WatchEndReason.HUNG_UP, WatchEndReason.REMOTE_HUNG_UP -> stringResource(R.string.wear_call_ended)
    WatchEndReason.DECLINED -> stringResource(R.string.wear_call_declined)
    WatchEndReason.ANSWERED_ELSEWHERE -> stringResource(R.string.wear_answered_elsewhere)
    WatchEndReason.CALLER_CANCELED -> stringResource(R.string.wear_missed_call)
    WatchEndReason.MOVED ->
        movedTo?.let { stringResource(R.string.wear_moved_to, it) } ?: stringResource(R.string.wear_call_moved)
    WatchEndReason.BUSY -> stringResource(R.string.wear_call_busy)
    // A call another device asked for, to an emergency number: refused, and the user is told why.
    WatchEndReason.FAILED ->
        if (originateTo != null && WatchEmergency.isEmergency(originateTo)) {
            stringResource(R.string.wear_err_emergency)
        } else {
            stringResource(R.string.wear_err_failed)
        }
    WatchEndReason.NO_NETWORK -> stringResource(R.string.wear_reason_no_network)
    WatchEndReason.NO_MICROPHONE -> stringResource(R.string.wear_reason_no_microphone)
    WatchEndReason.ENGINE_UNAVAILABLE -> stringResource(R.string.wear_reason_not_registered)
}
