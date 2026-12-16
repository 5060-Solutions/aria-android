package com.solutions5060.aria.video

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.aria_mobile.VideoCodec
import java.nio.ByteBuffer

/** No camera, network or account. Decode actual compressed packets and verify the picture. */
@RunWith(AndroidJUnit4::class)
class CodecPictureTest {
    @Test fun h264Landscape() = exercise(VideoCodec.H264, 640, 360)
    @Test fun h264Portrait() = exercise(VideoCodec.H264, 360, 640)
    @Test fun vp8Landscape() = exercise(VideoCodec.VP8, 640, 360)
    @Test fun vp8Portrait() = exercise(VideoCodec.VP8, 360, 640)

    private fun exercise(codec: VideoCodec, w: Int, h: Int) {
        assertTrue("Codec unavailable: $codec, supported: ${VideoCodecs.supported}", codec in VideoCodecs.supported)
        val y = ByteArray(w * h) { if (it % w < w / 2) 40 else 208.toByte() }
        val u = ByteArray(w * h / 4) { 96 }
        val v = ByteArray(w * h / 4) { 158.toByte() }
        val image = Picture(
            listOf(Plane(ByteBuffer.wrap(y), w, 1), Plane(ByteBuffer.wrap(u), w / 2, 1), Plane(ByteBuffer.wrap(v), w / 2, 1)),
            w, h,
        )
        var encoded = 0
        var decoded = 0
        var keyframes = 0
        var previousTime = 0L
        PictureDecoder(codec, null) { width, height, buffer ->
            assertEquals(w, width)
            assertEquals(h, height)
            val planes = requireNotNull(buffer).planes
            fun sample(plane: Int, x: Int, y: Int): Int = with(planes[plane]) {
                this.buffer.get(this.buffer.position() + y * rowStride + x * pixelStride).toInt() and 255
            }
            assertEquals(40.0, sample(0, w / 4, h / 2).toDouble(), 12.0)
            assertEquals(208.0, sample(0, w * 3 / 4, h / 2).toDouble(), 12.0)
            assertEquals(96.0, sample(1, w / 4, h / 4).toDouble(), 12.0)
            assertEquals(158.0, sample(2, w / 4, h / 4).toDouble(), 12.0)
            decoded++
        }.use { decoder ->
            CameraEncoder(codec, w, h) { data, time ->
                assertTrue(time > previousTime)
                previousTime = time
                encoded++
                val key = when (codec) {
                    VideoCodec.H264 -> Avc.hasParameters(data)
                    VideoCodec.VP8 -> data.first().toInt() and 1 == 0
                }
                if (key) keyframes++
                if (encoded == 1) assertTrue("First frame must be independently decodable", key)
                decoder.decode(data, time)
            }.use { encoder ->
                repeat(22) { i ->
                    encoder.encode(image, 1_000_000L + i * 50_000L, requestKey = i == 10)
                    decoder.drain()
                    SystemClock.sleep(22)
                }
                val end = SystemClock.elapsedRealtime() + 2_000
                while ((decoded < 5 || keyframes < 2) && SystemClock.elapsedRealtime() < end) {
                    encoder.drain()
                    decoder.drain()
                    SystemClock.sleep(5)
                }
            }
        }
        assertTrue("Only $decoded of $encoded pictures decoded", decoded >= 5)
        assertTrue("No keyframe after a sync request", keyframes >= 2)
    }
}
