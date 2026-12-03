package com.solutions5060.aria.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavFormatTest {

    private fun header(channels: Int, rate: Int, bits: Int, format: Int = 1): ByteArray {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36); h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray()); h.putInt(16)
        h.putShort(format.toShort()); h.putShort(channels.toShort()); h.putInt(rate)
        h.putInt(rate * channels * bits / 8); h.putShort((channels * bits / 8).toShort()); h.putShort(bits.toShort())
        h.put("data".toByteArray()); h.putInt(0)
        return h.array()
    }

    @Test
    fun readsTheCoresMonoSixteenBitFormat() {
        val f = WavFormat.parse(header(1, 8000, 16))!!
        assertEquals(1, f.channels)
        assertEquals(8000, f.sampleRate)
    }

    @Test
    fun readsStereo() {
        assertEquals(2, WavFormat.parse(header(2, 16000, 16))!!.channels)
    }

    @Test
    fun onlySixteenBitPcmIsPlayed() {
        assertNull(WavFormat.parse(header(1, 8000, 8)))
        assertNull(WavFormat.parse(header(1, 8000, 16, format = 3)))
    }

    @Test
    fun garbageIsRefused() {
        assertNull(WavFormat.parse(ByteArray(44)))
        assertNull(WavFormat.parse(ByteArray(10)))
        assertNull(WavFormat.parse(header(0, 8000, 16)))
        assertNull(WavFormat.parse(header(1, 0, 16)))
        assertNull(WavFormat.parse(header(3, 8000, 16)))
    }
}
