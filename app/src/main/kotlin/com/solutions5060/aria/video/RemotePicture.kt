package com.solutions5060.aria.video

import android.os.SystemClock
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.solutions5060.aria.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.aria_mobile.VideoSessionInterface
import java.util.concurrent.Executors

@Composable
internal fun RemotePicture(track: VideoSessionInterface, receive: Boolean, modifier: Modifier) {
    var aspect by remember(track) { mutableFloatStateOf(16f / 9f) }
    var visible by remember(track) { mutableStateOf(false) }
    var failed by remember(track) { mutableStateOf(false) }
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        if (receive) {
            val context = LocalContext.current
            val view = remember(track) { SurfaceView(context).apply { setSecure(true) } }
            AndroidView(factory = { view }, modifier = Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true))
            DisposableEffect(track, view) {
                val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
                var job: Job? = null
                val callback = object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        job?.cancel()
                        job = CoroutineScope(dispatcher).launch {
                            try {
                                val codec = track.info().codec
                                var size: Pair<Int, Int>? = null
                                var last = 0L
                                var waitingForKey = true
                                PictureDecoder(codec, holder.surface) { w, h, _ ->
                                    last = SystemClock.elapsedRealtime()
                                    size = w to h
                                }.use { decoder ->
                                    track.requestKeyframe()
                                    var displayed = false
                                    var ratio = 0f
                                    while (isActive) {
                                        val frame = track.receiveFrame()
                                        if (frame != null && (!waitingForKey || frame.keyframe)) {
                                            waitingForKey = !decoder.decode(frame.data, System.nanoTime() / 1_000)
                                            if (waitingForKey) track.requestKeyframe()
                                        } else decoder.drain()
                                        val live = last != 0L && SystemClock.elapsedRealtime() - last < 1_200
                                        val current = size?.let { it.first.toFloat() / it.second } ?: 16f / 9f
                                        if (live != displayed || ratio != current) {
                                            displayed = live
                                            ratio = current
                                            withContext(Dispatchers.Main.immediate) {
                                                visible = live
                                                aspect = current
                                                failed = false
                                            }
                                        }
                                        delay(if (frame == null) 12L else 1L)
                                    }
                                }
                            } catch (_: Exception) {
                                if (isActive) withContext(Dispatchers.Main.immediate) { failed = true }
                            }
                        }
                    }

                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        job?.cancel()
                        visible = false
                    }
                }
                view.holder.addCallback(callback)
                if (view.holder.surface.isValid) callback.surfaceCreated(view.holder)
                onDispose {
                    view.holder.removeCallback(callback)
                    job?.cancel()
                    dispatcher.close()
                }
            }
        }
        if (!receive || !visible || failed) {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(if (failed) R.string.video_unavailable else R.string.video_camera_off),
                    color = Color.White,
                )
            }
        }
    }
}
