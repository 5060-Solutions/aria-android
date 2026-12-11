package com.solutions5060.aria.wear.voicemail

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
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
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.voicemail.VoicemailJson
import com.solutions5060.aria.voicemail.VoicemailMessage
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.components.AriaScreen
import com.solutions5060.aria.wear.ui.components.RoundIconButton
import com.solutions5060.aria.wear.ui.components.RoundStyle
import com.solutions5060.aria.wear.ui.components.StateNote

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
    var positionMs by remember { mutableStateOf(0) }
    var durationMs by remember { mutableStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleteFailed by remember { mutableStateOf(false) }

    // Back from Bluetooth settings, a newly connected headset is picked up.
    LifecycleResumeEffect(Unit) {
        output = AudioOutputs.current(context)
        onPauseOrDispose {}
    }
    // Opening a message marks it read.
    LaunchedEffect(message.id) { model.markRead(message.id) }
    // While it plays, the progress ring follows the player; stopped, the ring is empty again.
    LaunchedEffect(playback) {
        when (playback) {
            PlaybackState.PLAYING -> while (true) {
                positionMs = player.positionMs()
                durationMs = player.durationMs()
                delay(PROGRESS_TICK_MS)
            }
            PlaybackState.IDLE, PlaybackState.FAILED -> {
                positionMs = 0
                durationMs = 0
            }
            else -> Unit
        }
    }
    // Leaving the screen stops playback and releases the player.
    DisposableEffect(player) { onDispose { player.stop() } }

    val callBack = VoicemailCallBack.target(message.callerId)
    VoicemailDetailContent(
        message = message,
        output = output,
        playback = playback,
        positionMs = positionMs,
        durationMs = durationMs,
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

private const val PROGRESS_TICK_MS = 250L

/**
 * One message as drawn: [onCallBack] is null when the caller's number was hidden. [positionMs]
 * and [durationMs] drive the progress ring; when the player has not reported a length yet the
 * message's own duration is used.
 */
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
    positionMs: Int = 0,
    durationMs: Int = 0,
) {
    val scheme = MaterialTheme.colorScheme
    val totalMs = if (durationMs > 0) durationMs else message.durationSecs * 1000
    val progress = if (totalMs > 0) (positionMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f
    val outputName = when (output) {
        AudioOutput.SPEAKER -> stringResource(R.string.wear_voicemail_output_speaker)
        AudioOutput.BLUETOOTH -> stringResource(R.string.wear_voicemail_output_headphones)
        AudioOutput.NONE -> null
    }
    val length = VoicemailJson.displayDuration(message.durationSecs)
    val timing = if (playback == PlaybackState.PLAYING || playback == PlaybackState.PAUSED) {
        "${VoicemailJson.displayDuration(positionMs / 1000)} / ${VoicemailJson.displayDuration(totalMs / 1000)}"
    } else {
        length
    }
    AriaScreen(title = callerLabel(message)) {
        item {
            Text(
                text = VoicemailJson.displayTime(message.createdAt),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (output == AudioOutput.NONE) {
            item { StateNote(stringResource(R.string.wear_voicemail_no_output)) }
            item {
                FilledTonalButton(onClick = onBluetoothSettings, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.wear_voicemail_bluetooth_settings))
                }
            }
        } else {
            item {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(PLAYER_RING)) {
                    if (playback == PlaybackState.LOADING) {
                        CircularProgressIndicator(modifier = Modifier.size(PLAYER_RING), strokeWidth = 5.dp)
                    } else {
                        CircularProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.size(PLAYER_RING),
                            strokeWidth = 5.dp,
                        )
                    }
                    RoundIconButton(
                        icon = if (playback == PlaybackState.PLAYING) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(
                            if (playback == PlaybackState.PLAYING) R.string.wear_voicemail_pause else R.string.wear_voicemail_play,
                        ),
                        onClick = onPlay,
                        size = 56.dp,
                        style = RoundStyle.Primary,
                        enabled = playback != PlaybackState.LOADING,
                    )
                }
            }
            item {
                Text(
                    text = "$timing · $outputName",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (playback == PlaybackState.FAILED) {
            item { StateNote(stringResource(R.string.wear_voicemail_play_failed), error = true) }
        }
        message.transcription?.takeIf { it.isNotBlank() }?.let { transcript ->
            item {
                Text(
                    text = "\u201C$transcript\u201D",
                    modifier = Modifier.padding(horizontal = 8.dp),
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
                icon = { Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(20.dp)) },
            ) { Text(stringResource(R.string.wear_voicemail_call_back)) }
        }
        item {
            FilledTonalButton(
                onClick = onDelete,
                modifier = Modifier.fillMaxWidth(),
                icon = { Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(20.dp)) },
            ) { Text(stringResource(R.string.wear_voicemail_delete)) }
        }
        if (deleteFailed) {
            item { StateNote(stringResource(R.string.wear_voicemail_delete_failed), error = true) }
        }
    }
}

private val PLAYER_RING = 72.dp
