package com.solutions5060.aria.wear.call

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.voicemail.AudioOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * In call > More: "Move to <nearby phone>" in one tap first (the device the PBX says is nearby,
 * else the first one it lists), then Hold or Resume, Audio (where the call is heard; shown only,
 * the watch cannot switch it from here), "Move to…" for the other devices, and Close. A failed
 * move is explained in place, with Cancel.
 */
@Composable
fun InCallMoreScreen(call: WatchCall, timerText: String, actions: InCallActions, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val answered = call.connectedAtElapsed != null && call.isLive
    // The originate leg carries no audio of its own, so there is nothing to move.
    val movable = answered && call.originate == null
    var targets by remember { mutableStateOf<List<MoveDevice>?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<MoveDevice?>(null) }
    var outcome by remember { mutableStateOf<MoveOutcome?>(null) }
    var showList by remember { mutableStateOf(false) }
    val audio = remember { actions.audioOutput() }
    LaunchedEffect(movable) {
        if (!movable) return@LaunchedEffect
        targets = try {
            actions.moveTargets()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
            emptyList()
        }
    }
    val moveTo: (MoveDevice) -> Unit = { device ->
        if (moving == null) {
            moving = device
            outcome = null
            scope.launch {
                outcome = try {
                    actions.moveTo(device)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MoveOutcome.Failed(null)
                }
                moving = null
            }
        }
    }
    val oneTap = targets?.let(MoveTargets::oneTap)
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    ScreenScaffold(scrollState = listState, timeText = { CallTimeText(timerText, live = call.phase == WatchCallPhase.Active) }) { padding ->
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val busy = moving
            val result = outcome
            when {
                busy != null -> item {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(Modifier.size(32.dp))
                        Text(stringResource(R.string.wear_moving), fontSize = 14.sp, textAlign = TextAlign.Center)
                    }
                }
                result != null -> {
                    item { Notice(moveOutcomeText(result), error = result !is MoveOutcome.Moved) }
                    item {
                        CallRow(
                            title = stringResource(R.string.wear_cancel),
                            subtitle = null,
                            icon = Icons.Filled.Close,
                            onClick = {
                                outcome = null
                                if (result is MoveOutcome.Moved) onDone()
                            },
                        )
                    }
                }
                showList -> {
                    item { Notice(stringResource(R.string.wear_move_to_other), error = false) }
                    items(targets.orEmpty()) { device ->
                        CallRow(
                            title = device.label,
                            subtitle = if (device.nearby) stringResource(R.string.wear_nearby) else null,
                            icon = deviceIcon(DeviceKinds.of(device.label, device.userAgent)),
                            onClick = { moveTo(device) },
                        )
                    }
                    item {
                        CallRow(
                            title = stringResource(R.string.wear_cancel),
                            subtitle = null,
                            icon = Icons.Filled.Close,
                            onClick = { showList = false },
                        )
                    }
                }
                else -> {
                    if (movable) {
                        val list = targets
                        when {
                            list == null -> item { CircularProgressIndicator(Modifier.size(28.dp)) }
                            loadFailed -> item { Notice(stringResource(R.string.wear_err_network), error = true) }
                            oneTap == null -> item { Notice(stringResource(R.string.wear_move_none), error = false) }
                            else -> item {
                                CallRow(
                                    title = stringResource(R.string.wear_move_to_device, oneTap.label),
                                    subtitle = if (oneTap.nearby) stringResource(R.string.wear_move_nearby_one_tap) else null,
                                    icon = deviceIcon(DeviceKinds.of(oneTap.label, oneTap.userAgent)),
                                    onClick = { moveTo(oneTap) },
                                    emphasized = true,
                                )
                            }
                        }
                    }
                    item {
                        val held = call.phase == WatchCallPhase.Held
                        CallRow(
                            title = stringResource(if (held) R.string.wear_resume else R.string.wear_hold),
                            subtitle = null,
                            icon = if (held) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            onClick = { actions.setHold(!held) },
                            enabled = answered,
                        )
                    }
                    item {
                        CallInfoRow(
                            title = stringResource(R.string.wear_audio),
                            subtitle = audioText(audio),
                            icon = Icons.Filled.Hearing,
                        )
                    }
                    if (movable && (targets?.size ?: 0) > 1) {
                        item {
                            CallRow(
                                title = stringResource(R.string.wear_move_to_other),
                                subtitle = null,
                                icon = Icons.Filled.SwapHoriz,
                                onClick = { showList = true },
                            )
                        }
                    }
                    item {
                        CallRow(
                            title = stringResource(R.string.wear_close),
                            subtitle = null,
                            icon = Icons.Filled.Close,
                            onClick = onDone,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Notice(text: String, error: Boolean) {
    Text(
        text = text,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        fontSize = 14.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun audioText(output: AudioOutput): String = when (output) {
    AudioOutput.SPEAKER -> stringResource(R.string.wear_audio_watch_speaker)
    AudioOutput.BLUETOOTH -> stringResource(R.string.wear_audio_earbuds)
    AudioOutput.NONE -> stringResource(R.string.wear_audio_none)
}

@Composable
internal fun moveOutcomeText(outcome: MoveOutcome): String = when (outcome) {
    is MoveOutcome.Moved -> stringResource(R.string.wear_moved_to, outcome.label)
    MoveOutcome.NotMovable -> stringResource(R.string.wear_move_not_movable)
    MoveOutcome.TargetUnavailable -> stringResource(R.string.wear_move_target_unavailable)
    is MoveOutcome.Failed -> outcome.detail?.takeIf { it.isNotBlank() } ?: stringResource(R.string.wear_move_failed)
    MoveOutcome.NotFound -> stringResource(R.string.wear_move_failed)
}
