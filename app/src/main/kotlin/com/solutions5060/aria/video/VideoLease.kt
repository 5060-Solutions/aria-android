package com.solutions5060.aria.video

import uniffi.aria_mobile.VideoFrame
import uniffi.aria_mobile.VideoInfo
import uniffi.aria_mobile.VideoSessionInterface

/**
 * The expanded dialog, the decoder and an analyzer already holding an image can outlive the tile.
 * Close the send gate before dropping the UniFFI handle. Late callbacks on this lease cannot reach
 * a fresh lease for the same call or throw from an already freed native handle.
 */
internal class VideoLease(
    private val handle: VideoSessionInterface,
    private val release: () -> Unit,
) : VideoSessionInterface, AutoCloseable {
    private var ended: VideoInfo? = null

    @Synchronized override fun info(): VideoInfo = ended ?: handle.info()

    @Synchronized override fun receiveFrame(): VideoFrame? = if (ended != null) null else handle.receiveFrame()

    @Synchronized override fun requestKeyframe() {
        if (ended == null) handle.requestKeyframe()
    }

    @Synchronized override fun setSending(enabled: Boolean) = ended == null && handle.setSending(enabled)

    @Synchronized override fun takeKeyframeRequest() = ended == null && handle.takeKeyframeRequest()

    @Synchronized override fun sendFrame(data: ByteArray, captureTimeUs: ULong) =
        ended == null && handle.sendFrame(data, captureTimeUs)

    @Synchronized override fun close() {
        if (ended != null) return
        handle.setSending(false)
        ended = handle.info().copy(sending = false, ended = true, canSend = false, canReceive = false)
        release()
    }
}
