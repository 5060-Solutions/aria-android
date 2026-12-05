package com.solutions5060.aria.wear.voicemail

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.voicemail.VoicemailJson
import com.solutions5060.aria.voicemail.VoicemailMessage
import com.solutions5060.aria.wear.R

@Composable
fun VoicemailDetailScreen(id: String, onCallBack: (number: String) -> Unit, onDeleted: () -> Unit) {
    val model: VoicemailViewModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refresh() }

    val message = (state as? VoicemailState.Loaded)?.messages?.firstOrNull { it.id == id }
    when {
        message != null -> Detail(model, message, onCallBack, onDeleted)
        state is VoicemailState.Failed -> Box(
            Modifier.fillMaxSize().clickable { model.refresh() }.padding(24.dp),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.wear_error_load), textAlign = TextAlign.Center) }
        state is VoicemailState.Loading -> Box(Modifier.fillMaxSize())
        else -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.wear_voicemail_empty), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Detail(
    model: VoicemailViewModel,
    message: VoicemailMessage,
    onCallBack: (String) -> Unit,
    onDeleted: () -> Unit,
) {
    val context = LocalContext.current
    val player = remember { WatchVoicemailPlayer(context) }
    var output by remember { mutableStateOf(AudioOutputs.current(context)) }
    var playback by remember { mutableStateOf(PlaybackState.IDLE) }
    var audio by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleteFailed by remember { mutableStateOf(false) }

    // Back from Bluetooth settings, a newly connected headset is picked up.
    LifecycleResumeEffect(Unit) {
        output = AudioOutputs.current(context)
        onPauseOrDispose {}
    }
    // Opening a message marks it read.
    LaunchedEffect(message.id) { model.markRead(message.id) }
    // Leaving the screen stops playback and releases the player.
    DisposableEffect(player) { onDispose { player.stop() } }

    val callBack = VoicemailCallBack.target(message.callerId)
    VoicemailDetailContent(
        message = message,
        output = output,
        playback = playback,
        deleteFailed = deleteFailed,
        onBluetoothSettings = {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        },
        onPlay = play@{
            output = AudioOutputs.current(context)
            if (output == AudioOutput.NONE || playback == PlaybackState.LOADING) return@play
            val previous = playback
            playback = Playback.next(previous, PlaybackEvent.TAP)
            val onStarted = { playback = Playback.next(playback, PlaybackEvent.STARTED) }
            val onDone = {
                playback = Playback.next(playback, PlaybackEvent.FINISHED)
                audio = null
            }
            val onError = {
                playback = Playback.next(playback, PlaybackEvent.ERROR)
                audio = null
            }
            when (previous) {
                PlaybackState.PLAYING -> player.pause()
                PlaybackState.PAUSED -> player.play(audio.orEmpty(), onStarted, onDone, onError)
                else -> model.audioUrl(message.id) { url ->
                    if (url == null) {
                        onError()
                    } else {
                        audio = url
                        player.play(url, onStarted, onDone, onError)
                    }
                }
            }
        },
        onCallBack = callBack?.let { number -> { onCallBack(number) } },
        onDelete = {
            deleteFailed = false
            confirmDelete = true
        },
    )

    AlertDialog(
        visible = confirmDelete,
        onDismissRequest = { confirmDelete = false },
        confirmButton = {
            Button(onClick = {
                confirmDelete = false
                player.stop()
                model.delete(message.id) { ok ->
                    if (ok) onDeleted() else deleteFailed = true
                }
            }) { Text(stringResource(R.string.wear_voicemail_delete)) }
        },
        dismissButton = {
            FilledTonalButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.wear_cancel)) }
        },
        title = { Text(stringResource(R.string.wear_voicemail_delete_confirm), textAlign = TextAlign.Center) },
    )
}

/** One message as drawn: [onCallBack] is null when the caller's number was hidden. */
@Composable
fun VoicemailDetailContent(
    message: VoicemailMessage,
    output: AudioOutput,
    playback: PlaybackState,
    deleteFailed: Boolean,
    onBluetoothSettings: () -> Unit,
    onPlay: () -> Unit,
    onCallBack: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    val listState = rememberScalingLazyListState()
    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Text(
                    text = callerLabel(message),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            item {
                Text(
                    text = "${VoicemailJson.displayTime(message.createdAt)} · ${VoicemailJson.displayDuration(message.durationSecs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (output == AudioOutput.NONE) {
                item {
                    Text(
                        text = stringResource(R.string.wear_voicemail_no_output),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                item {
                    FilledTonalButton(onClick = onBluetoothSettings, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.wear_voicemail_bluetooth_settings))
                    }
                }
            }
            item {
                Button(
                    onClick = onPlay,
                    enabled = output != AudioOutput.NONE && playback != PlaybackState.LOADING,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(if (playback == PlaybackState.PLAYING) R.string.wear_voicemail_pause else R.string.wear_voicemail_play))
                }
            }
            if (playback == PlaybackState.FAILED) {
                item {
                    Text(
                        stringResource(R.string.wear_voicemail_play_failed),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            // After Play, so the main action is in view without scrolling past a long transcript.
            message.transcription?.let { transcript ->
                item {
                    Text(
                        text = stringResource(R.string.wear_voicemail_transcript),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item {
                    Text(
                        text = transcript,
                        modifier = Modifier.padding(horizontal = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            item {
                FilledTonalButton(
                    onClick = { onCallBack?.invoke() },
                    enabled = onCallBack != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.wear_voicemail_call_back)) }
            }
            item {
                FilledTonalButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.wear_voicemail_delete))
                }
            }
            if (deleteFailed) {
                item {
                    Text(
                        stringResource(R.string.wear_voicemail_delete_failed),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
