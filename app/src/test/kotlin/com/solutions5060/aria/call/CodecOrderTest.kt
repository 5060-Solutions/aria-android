package com.solutions5060.aria.call

import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.aria_mobile.AudioCodec

class CodecOrderTest {

    private val d = CodecOrder.DEFAULT

    @Test
    fun theDefaultIsTheCoresOrder() {
        assertEquals(listOf(AudioCodec.OPUS, AudioCodec.PCMU, AudioCodec.PCMA), CodecOrder.offered(d))
    }

    @Test
    fun g722CanFollowOpusAndStaysOffForSavedPreferencesUntilEnabled() {
        val old = CodecOrder.decode("OPUS:1,PCMU:1,PCMA:0,G729:0")
        assertEquals(listOf(AudioCodec.OPUS, AudioCodec.PCMU), CodecOrder.offered(old))
        val order = CodecOrder.setEnabled(CodecOrder.move(old, 4, -3), AudioCodec.G722, true)
        val loaded = CodecOrder.decode(CodecOrder.encode(order))
        assertEquals(listOf(AudioCodec.OPUS, AudioCodec.G722, AudioCodec.PCMU), CodecOrder.offered(loaded))
        assertEquals("G.722", CodecPreferences.labelForSdp("G722"))
    }

    @Test
    fun movingIsClamped() {
        assertEquals(listOf(AudioCodec.PCMU, AudioCodec.OPUS, AudioCodec.PCMA), CodecOrder.offered(CodecOrder.move(d, 1, -1)))
        assertEquals(d, CodecOrder.move(d, 0, -1))
        assertEquals(d, CodecOrder.move(d, 9, 1))
        assertEquals(AudioCodec.OPUS, CodecOrder.move(d, 0, 10).last().codec)
    }

    @Test
    fun theLastEnabledCodecStaysOn() {
        var l = CodecOrder.setEnabled(d, AudioCodec.OPUS, false)
        l = CodecOrder.setEnabled(l, AudioCodec.PCMU, false)
        assertEquals(listOf(AudioCodec.PCMA), CodecOrder.offered(l))
        assertEquals(l, CodecOrder.setEnabled(l, AudioCodec.PCMA, false))
        assertEquals(listOf(AudioCodec.PCMA, AudioCodec.G729), CodecOrder.offered(CodecOrder.setEnabled(l, AudioCodec.G729, true)))
    }

    @Test
    fun encodingRoundTripsAndToleratesJunk() {
        val custom = CodecOrder.setEnabled(CodecOrder.move(d, 2, -2), AudioCodec.G729, true)
        assertEquals(custom, CodecOrder.decode(CodecOrder.encode(custom)))
        assertEquals(d, CodecOrder.decode(null))
        assertEquals(d, CodecOrder.decode("OPUS:0,PCMU:0"))
        val partial = CodecOrder.decode("PCMA:1,NOPE:1,PCMA:0")
        assertEquals(listOf(AudioCodec.PCMA), CodecOrder.offered(partial))
        assertEquals(5, partial.size)
    }
}
