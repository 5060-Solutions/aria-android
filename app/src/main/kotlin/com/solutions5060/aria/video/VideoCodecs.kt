package com.solutions5060.aria.video

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.view.Surface
import uniffi.aria_mobile.VideoCodec
import java.nio.ByteBuffer

private val VideoCodec.mime get() = when (this) {
    VideoCodec.H264 -> MediaFormat.MIMETYPE_VIDEO_AVC
    VideoCodec.VP8 -> MediaFormat.MIMETYPE_VIDEO_VP8
}

internal object VideoCodecs {
    const val FPS = 24
    const val LONG_SIDE = 640
    const val SHORT_SIDE = 360

    fun encodingFormat(codec: VideoCodec, width: Int, height: Int): MediaFormat =
        MediaFormat.createVideoFormat(codec.mime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setInteger(MediaFormat.KEY_BIT_RATE, 480_000)
            if (codec == VideoCodec.H264) {
                setInteger(MediaFormat.KEY_PROFILE, CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, CodecProfileLevel.AVCLevel31)
                if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
        }

    fun decodingFormat(codec: VideoCodec): MediaFormat =
        MediaFormat.createVideoFormat(codec.mime, LONG_SIDE, SHORT_SIDE).apply {
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 512 * 1024)
        }

    private val candidates by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS) }
    fun encoderFor(format: MediaFormat): String? = candidates.findEncoderForFormat(format)
    fun decoderFor(format: MediaFormat): String? = candidates.findDecoderForFormat(format)

    /** Do not advertise an installed decoder unless we can also encode our rotated camera format. */
    val supported: List<VideoCodec> by lazy {
        VideoCodec.entries.filter { codec ->
            runCatching {
                decoderFor(decodingFormat(codec)) != null &&
                    encoderFor(encodingFormat(codec, LONG_SIDE, SHORT_SIDE)) != null &&
                    encoderFor(encodingFormat(codec, SHORT_SIDE, LONG_SIDE)) != null
            }.getOrDefault(false)
        }
    }
}

private fun ByteBuffer.bytes(): ByteArray = ByteArray(remaining()).also { get(it) }
private fun Image.planes420() = planes.map { Plane(it.buffer, it.rowStride, it.pixelStride) }

private fun startCodec(name: String?, format: MediaFormat, surface: Surface?, flags: Int): MediaCodec {
    val codec = MediaCodec.createByCodecName(requireNotNull(name))
    try {
        codec.configure(format, surface, null, flags)
        codec.start()
        return codec
    } catch (e: Exception) {
        codec.release()
        throw e
    }
}

/** Runs only on the camera analysis worker. No camera or codec work runs on the audio thread. */
internal class CameraEncoder(
    private val type: VideoCodec,
    private val width: Int,
    private val height: Int,
    private val output: (ByteArray, Long) -> Unit,
) : AutoCloseable {
    private val format = VideoCodecs.encodingFormat(type, width, height)
    private val encoder = startCodec(VideoCodecs.encoderFor(format), format, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    private val info = MediaCodec.BufferInfo()
    private var parameterSets = byteArrayOf()
    private var forceKey = false
    private var nextTimeUs = 0L

    fun encode(source: Picture, timeUs: Long, requestKey: Boolean) {
        forceKey = requestKey || forceKey
        drain()
        if (timeUs < nextTimeUs) return
        val index = encoder.dequeueInputBuffer(0)
        if (index < 0) return
        if (forceKey) {
            encoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
            forceKey = false
        }
        val image = requireNotNull(encoder.getInputImage(index))
        source.centerCropTo(image.planes420(), width, height)
        encoder.queueInputBuffer(index, 0, width * height * 3 / 2, timeUs, 0)
        // Accumulate fractional intervals. Discard missed periods instead of catching up in bursts.
        val period = 1_000_000L / VideoCodecs.FPS
        nextTimeUs = if (timeUs - nextTimeUs >= period) timeUs + period else nextTimeUs + period
        drain()
    }

    fun drain() {
        repeat(8) {
            val index = encoder.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (type == VideoCodec.H264) {
                    val meta = encoder.outputFormat
                    val sps = meta.getByteBuffer("csd-0")?.duplicate()?.bytes()?.let(Avc::annexB)
                    val pps = meta.getByteBuffer("csd-1")?.duplicate()?.bytes()?.let(Avc::annexB)
                    if (sps != null) parameterSets = sps + (pps ?: byteArrayOf())
                }
                return@repeat
            }
            if (index < 0) return
            val data = try {
                requireNotNull(encoder.getOutputBuffer(index)).bytes()
            } finally {
                encoder.releaseOutputBuffer(index, false)
            }
            if (data.isEmpty()) return@repeat
            val bytes = if (type == VideoCodec.H264) requireNotNull(Avc.annexB(data)) else data
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                if (type == VideoCodec.H264 && Avc.hasParameters(bytes)) parameterSets = bytes
                return@repeat
            }
            val sync = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            val frame = if (type == VideoCodec.H264 && sync && !Avc.hasParameters(bytes)) {
                check(Avc.hasParameters(parameterSets))
                parameterSets + bytes
            } else bytes
            output(frame, info.presentationTimeUs)
        }
    }

    override fun close() = encoder.release()
}

/** A null surface provides a YUV decoder for the generated-picture instrumented tests. */
internal class PictureDecoder(
    type: VideoCodec,
    private val surface: Surface?,
    private val onPicture: (Int, Int, Image?) -> Unit,
) : AutoCloseable {
    private val format = VideoCodecs.decodingFormat(type).apply {
        if (surface == null) setInteger(MediaFormat.KEY_COLOR_FORMAT, COLOR_FormatYUV420Flexible)
    }
    private val decoder = startCodec(VideoCodecs.decoderFor(format), format, surface, 0)
    private val info = MediaCodec.BufferInfo()
    private var width = VideoCodecs.LONG_SIDE
    private var height = VideoCodecs.SHORT_SIDE

    fun decode(bytes: ByteArray, timeUs: Long): Boolean {
        drain()
        val index = decoder.dequeueInputBuffer(0)
        if (index < 0) return false
        val input = requireNotNull(decoder.getInputBuffer(index))
        if (input.remaining() < bytes.size) {
            decoder.queueInputBuffer(index, 0, 0, timeUs, 0)
            return false
        }
        input.put(bytes)
        decoder.queueInputBuffer(index, 0, bytes.size, timeUs, 0)
        drain()
        return true
    }

    fun drain() {
        repeat(8) {
            val index = decoder.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val meta = decoder.outputFormat
                width = meta.getInteger(MediaFormat.KEY_WIDTH)
                height = meta.getInteger(MediaFormat.KEY_HEIGHT)
                if (meta.containsKey("crop-right") && meta.containsKey("crop-bottom")) {
                    width = 1 + meta.getInteger("crop-right") - meta.getInteger("crop-left")
                    height = 1 + meta.getInteger("crop-bottom") - meta.getInteger("crop-top")
                }
                return@repeat
            }
            if (index < 0) return
            try {
                if (info.size > 0) onPicture(width, height, if (surface == null) decoder.getOutputImage(index) else null)
            } finally {
                decoder.releaseOutputBuffer(index, surface != null && info.size > 0)
            }
        }
    }

    override fun close() = decoder.release()
}
