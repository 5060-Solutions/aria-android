package com.solutions5060.aria.video

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.solutions5060.aria.R
import com.solutions5060.aria.service.PhoneLines
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import uniffi.aria_mobile.VideoInfo
import uniffi.aria_mobile.VideoSessionInterface

private fun Context.unlocked(): Boolean =
    getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false &&
        getSystemService(PowerManager::class.java)?.isInteractive == true

/** The call screen also appears above the lock screen. Never show remote pictures there. */
@Composable
internal fun CallVideoTile(callId: String, hangUp: () -> Unit, lineId: String? = null) = key(callId) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var track by remember { mutableStateOf<VideoLease?>(null) }
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var foreground by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (event == Lifecycle.Event.ON_STOP) expanded = false
            if (!resumed) foreground = false
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            track?.close()
            track = null
        }
    }
    LaunchedEffect(owner) {
        for (attempt in 1..20) {
            track = PhoneLines.engine(lineId)?.videoSession(callId)?.let { VideoLease(it, it::close) }
            if (track != null) break
            delay(100)
        }
        val video = track
        if (video != null) {
            while (isActive) {
                val state = video.info()
                if (state.ended) break
                val unlocked = context.unlocked()
                foreground = resumed && unlocked && !state.paused
                if (!unlocked || state.paused) expanded = false
                info = state
                delay(150)
            }
        }
        expanded = false
        unavailable = true
    }
    val state = info
    val video = track
    when {
        unavailable -> Text(stringResource(R.string.video_audio_only))
        state == null || video == null -> CircularProgressIndicator()
        else -> {
            val open = stringResource(R.string.video_open)
            Box(
                Modifier.size(208.dp, 117.dp).clip(RoundedCornerShape(18.dp))
                    .clickable(enabled = foreground, onClickLabel = open, role = Role.Button) { expanded = true },
                contentAlignment = Alignment.BottomEnd,
            ) {
                if (!expanded && foreground) RemotePicture(video, state.canReceive, Modifier.fillMaxSize())
                Icon(Icons.Default.OpenInFull, open, Modifier.padding(12.dp), tint = Color.White)
            }
            if (expanded) {
                VideoControls(video, state, foreground, close = { expanded = false }, hangUp = hangUp)
            }
        }
    }
}

@Composable
internal fun VideoControls(
    track: VideoSessionInterface,
    info: VideoInfo,
    foreground: Boolean,
    close: () -> Unit,
    hangUp: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var source by remember(track) { mutableStateOf<CameraSource?>(null) }
    var front by remember(track) { mutableStateOf(true) }
    var ready by remember(track) { mutableStateOf(false) }
    var sharing by remember(track) { mutableStateOf(false) }
    var waiting by remember(track) { mutableStateOf(false) }
    var error by remember(track) { mutableStateOf<Int?>(null) }

    fun stop() {
        source?.close()
        source = null
        ready = false
        sharing = false
    }

    fun preview() {
        stop()
        if (!foreground || !context.unlocked() || !info.canSend) return
        source = CameraSource(info.codec, track, front)
        error = null
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) waiting = true else error = R.string.video_permission
    }
    DisposableEffect(owner, track) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) stop()
            if (event == Lifecycle.Event.ON_STOP) waiting = false
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            stop()
        }
    }
    LaunchedEffect(track, sharing) {
        // Rekeying or a brief remote hold may reset native consent between UI polls.
        while (isActive && sharing) {
            if (!track.info().sending) stop() else delay(150)
        }
    }
    LaunchedEffect(waiting, foreground, info.canSend, info.paused) {
        if (!foreground || !info.canSend || info.paused) stop()
        if (waiting && foreground && info.canSend) {
            waiting = false
            preview()
        }
    }
    fun dismiss() {
        stop()
        close()
    }
    Dialog(
        onDismissRequest = ::dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(if (info.encrypted) R.string.video_secure else R.string.video_insecure),
                        modifier = Modifier.weight(1f),
                        color = if (info.encrypted) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = ::dismiss) { Text(stringResource(R.string.video_done)) }
                }
                val camera = source
                Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black), contentAlignment = Alignment.BottomEnd) {
                    if (foreground) RemotePicture(track, info.canReceive, Modifier.fillMaxSize())
                    if (camera != null && foreground) key(camera) {
                        fun failed() {
                            if (camera === source) {
                                stop()
                                error = R.string.video_unavailable
                            }
                        }
                        val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
                        DisposableEffect(camera, view) {
                            camera.bind(owner, view, ready = { if (camera === source) ready = true }, failure = ::failed)
                            onDispose { camera.close() }
                        }
                        Box(Modifier.padding(10.dp).size(112.dp, 164.dp).clip(RoundedCornerShape(16.dp)), contentAlignment = Alignment.BottomCenter) {
                            AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
                            Text(
                                stringResource(if (sharing) R.string.video_sharing else R.string.video_preview_only),
                                color = Color.White,
                                modifier = Modifier.background(if (sharing) Color(0xff006e4d) else Color.Black).padding(6.dp),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (camera == null && info.canSend) {
                        Button(
                            enabled = foreground,
                            onClick = {
                                front = true
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                    preview()
                                } else permission.launch(Manifest.permission.CAMERA)
                            },
                        ) { Text(stringResource(R.string.video_preview)) }
                    } else if (camera != null && !sharing) {
                        IconButton(onClick = { front = !front; preview() }) {
                            Icon(Icons.Default.Cameraswitch, stringResource(R.string.video_switch))
                        }
                        Button(enabled = ready && foreground, onClick = {
                            if (camera === source && context.unlocked() && camera.share()) {
                                sharing = true
                            } else {
                                stop()
                                error = R.string.video_unavailable
                            }
                        }) { Text(stringResource(R.string.video_share)) }
                        IconButton(onClick = ::stop) {
                            Icon(Icons.Default.VideocamOff, stringResource(R.string.video_stop))
                        }
                    } else if (sharing) {
                        Button(onClick = ::stop) { Text(stringResource(R.string.video_stop)) }
                    }
                }
                Button(
                    onClick = { dismiss(); hangUp() },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.ui_call_hang_up)) }
            }
        }
    }
}
