package com.solutions5060.aria.video

import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import uniffi.aria_mobile.VideoCodec
import uniffi.aria_mobile.VideoSessionInterface
import java.util.concurrent.Executors

/**
 * Each preview has its own gate. A retired gate can never send into a later share, even when an
 * encoder finishes after the UI closed that preview. The core also checks consent on every packet.
 */
internal class SendGate(private val track: VideoSessionInterface) {
    private var retired = false
    @Volatile var sharing = false
        private set

    @Synchronized fun share(): Boolean {
        if (!retired && !sharing) sharing = track.setSending(true)
        return sharing
    }

    @Synchronized fun push(frame: ByteArray, timeUs: Long): Boolean =
        sharing && track.sendFrame(frame, timeUs.toULong())

    @Synchronized fun requestKey(): Boolean = sharing && track.takeKeyframeRequest()

    @Synchronized fun stop() {
        retired = true
        if (sharing) {
            sharing = false
            track.setSending(false)
        }
    }
}

/** Bind only our two use cases. Closing a call must never unbind the setup scanner. */
internal class CameraSource(
    private val codec: VideoCodec,
    track: VideoSessionInterface,
    private val front: Boolean,
) : AutoCloseable {
    private val gate = SendGate(track)
    private val worker = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private var encoder: CameraEncoder? = null
    private var firstAnalysis = true
    private var view: PreviewView? = null
    private var closed = false
    private var streaming = false
    private var listener: Observer<PreviewView.StreamState>? = null

    fun bind(owner: LifecycleOwner, view: PreviewView, ready: () -> Unit, failure: () -> Unit) {
        if (closed) return
        this.view = view
        val main = ContextCompat.getMainExecutor(view.context)
        val camera = ProcessCameraProvider.getInstance(view.context)
        camera.addListener({
            if (closed) return@addListener
            try {
                val manager = camera.get()
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val resolution = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(VideoCodecs.LONG_SIDE, VideoCodecs.SHORT_SIDE),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build()
                view.scaleType = PreviewView.ScaleType.FIT_CENTER
                val display = Preview.Builder().setResolutionSelector(resolution).build()
                val frames = ImageAnalysis.Builder()
                    .setResolutionSelector(resolution)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageRotationEnabled(true)
                    .build()
                provider = manager
                preview = display
                analysis = frames
                display.setSurfaceProvider(view.surfaceProvider)
                frames.setAnalyzer(worker) { image ->
                    try {
                        if (gate.sharing) encode(image)
                    } catch (_: Exception) {
                        gate.stop()
                        main.execute { if (!closed) failure() }
                    } finally {
                        image.close()
                    }
                }
                val observer = Observer<PreviewView.StreamState> { state ->
                    if (!closed && state == PreviewView.StreamState.STREAMING) {
                        streaming = true
                        ready()
                    } else if (!closed && streaming) {
                        // Another app took the camera or the screen turned off. Never auto-resume.
                        failure()
                    }
                }
                listener = observer
                view.previewStreamState.observe(owner, observer)
                manager.bindToLifecycle(owner, selector, display, frames)
            } catch (_: Exception) {
                failure()
            }
        }, main)
    }

    fun share(): Boolean = streaming && !closed && gate.share()

    private fun encode(image: ImageProxy) {
        // KEEP_ONLY_LATEST may have retained one image captured before the share tap.
        if (firstAnalysis) {
            firstAnalysis = false
            return
        }
        val crop = image.cropRect
        val data = Picture(
            image.planes.map { Plane(it.buffer, it.rowStride, it.pixelStride) },
            crop.width(), crop.height(), crop.left, crop.top,
        )
        val writer = encoder ?: run {
            val landscape = data.width >= data.height
            val w = minOf(data.width, if (landscape) VideoCodecs.LONG_SIDE else VideoCodecs.SHORT_SIDE) and -2
            val h = minOf(data.height, if (landscape) VideoCodecs.SHORT_SIDE else VideoCodecs.LONG_SIDE) and -2
            CameraEncoder(codec, w, h) { bytes, time -> gate.push(bytes, time) }.also { encoder = it }
        }
        writer.encode(data, image.imageInfo.timestamp / 1_000, gate.requestKey())
    }

    override fun close() {
        if (closed) return
        gate.stop()
        closed = true
        listener?.let { view?.previewStreamState?.removeObserver(it) }
        analysis?.clearAnalyzer()
        val owned = listOfNotNull(preview, analysis)
        if (owned.isNotEmpty()) provider?.unbind(*owned.toTypedArray())
        worker.execute {
            try {
                encoder?.close()
            } catch (_: IllegalStateException) {
                // The platform may reclaim a codec before the camera is released.
            }
        }
        worker.shutdown()
    }
}
