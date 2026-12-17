package com.solutions5060.aria.video

import com.solutions5060.aria.call.CallPhase
import com.solutions5060.aria.call.CallUiState
import com.solutions5060.aria.call.EmergencyRouting
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test
import uniffi.aria_mobile.CallDirection
import uniffi.aria_mobile.VideoCodec
import uniffi.aria_mobile.VideoInfo
import uniffi.aria_mobile.VideoSessionInterface

class VideoPolicyTest {
    @Test fun trackNeedsAnExplicitChoiceAndAnUninterruptedOneToOneCall() {
        val normal = CallUiState("a", "id-a", "sip:123@example.org", null, CallDirection.INBOUND, CallPhase.ACTIVE)
        assertFalse(VideoOptions.eligible(normal, true))
        val optedIn = normal.copy(videoRequested = true)
        assertTrue(VideoOptions.eligible(optedIn, true))
        assertFalse(VideoOptions.eligible(optedIn, false))
        for (phase in CallPhase.entries - CallPhase.ACTIVE) {
            assertFalse(VideoOptions.eligible(optedIn.copy(phase = phase), true))
        }
        listOf(
            optedIn.copy(callId = null),
            optedIn.copy(transferring = true),
            optedIn.copy(onHold = true),
            optedIn.copy(inConference = true),
            optedIn.copy(reconnecting = true),
            optedIn.copy(movingFrom = "Desk"),
            optedIn.copy(holdReturnId = "x"),
            optedIn.copy(originateTo = "123"),
            optedIn.copy(returning = true),
            optedIn.copy(pulling = true),
        ).forEach { assertFalse(VideoOptions.eligible(it, true)) }
    }

    @Test fun hideVideoForServiceAndEmergencyNumbers() {
        val previous = EmergencyRouting.coreCheck
        try {
            EmergencyRouting.coreCheck = { it == "911" }
            for (target in listOf("", "911", "*97", "#31#123")) assertFalse(VideoOptions.dialable(target))
            assertTrue(VideoOptions.dialable("1001"))
        } finally {
            EmergencyRouting.coreCheck = previous
        }
    }

    @Test fun pushedCallsCanFindOnlyTheirOwnRecentOffers() {
        val offers = VideoOffers()
        val h = listOf(VideoCodec.H264)
        val v = listOf(VideoCodec.VP8)
        offers.update("a", h + h)
        offers.update("b", v)
        assertEquals(h, offers.available("a", true))
        assertEquals(v, offers.available("b", true))
        assertTrue(offers.available("a", false).isEmpty())
        assertTrue(offers.available("c", true).isEmpty())
        offers.forget("a")
        assertTrue(offers.available("a", true).isEmpty())
        offers.update("b", emptyList())
        assertTrue(offers.available("b", true).isEmpty())
        repeat(9) { offers.update("ring-$it", h) }
        assertTrue(offers.available("ring-0", true).isEmpty())
        assertEquals(h, offers.available("ring-8", true))
    }

    @Test fun stalePreviewNeverLeaksIntoTheNextShare() {
        var sending = false
        var permit = true
        var frames = 0
        val session = object : VideoSessionInterface {
            override fun info() = VideoInfo(VideoCodec.H264, true, true, true, sending, false, false, 0uL, 0uL, 0uL)
            override fun receiveFrame() = null
            override fun requestKeyframe() = Unit
            override fun takeKeyframeRequest() = false
            override fun setSending(enabled: Boolean): Boolean {
                sending = enabled && permit
                return sending || !enabled
            }
            override fun sendFrame(data: ByteArray, captureTimeUs: ULong): Boolean {
                check(sending)
                frames++
                return true
            }
        }
        val prior = SendGate(session)
        val picture = byteArrayOf(1, 2, 3)
        assertFalse(prior.push(picture, 1))
        assertTrue(prior.share())
        assertTrue(prior.push(picture, 2))
        prior.stop()
        assertFalse(sending)
        val next = SendGate(session)
        permit = false
        assertFalse(next.share())
        permit = true
        assertTrue(next.share())
        assertFalse(prior.share())
        assertFalse(prior.push(picture, 3))
        prior.stop()
        assertTrue(next.push(picture, 4))
        assertEquals(2, frames)
        next.stop()
        var freed = 0
        val retiring = VideoLease(session) { freed++ }
        val oldDialog = SendGate(retiring)
        assertTrue(oldDialog.share())
        retiring.close()
        assertFalse(sending)
        assertTrue(retiring.info().ended)
        val fresh = SendGate(session)
        assertTrue(fresh.share())
        oldDialog.stop()
        retiring.close()
        assertEquals(1, freed)
        assertTrue(sending)
        assertFalse(retiring.sendFrame(picture, 5uL))
        assertFalse(retiring.setSending(true))
        assertNull(retiring.receiveFrame())
        assertTrue(fresh.push(picture, 6))
        assertEquals(3, frames)
    }

    @Test fun paddedRotatedCropRespectsLumaAndInterleavedChromaOffsets() {
        val y = ByteBuffer.wrap(ByteArray(8 * 6) { it.toByte() })
        val uv = ByteBuffer.wrap(ByteArray(8 * 3) { (100 + it).toByte() })
        val src = Picture(listOf(Plane(y, 8, 1), Plane(uv, 8, 2), Plane(uv.duplicate().apply { position(1) }, 8, 2)), 6, 6)
        val luma = ByteBuffer.allocate(6)
        val dest = ByteBuffer.allocate(4)
        src.centerCropTo(
            listOf(
                Plane(luma, 3, 1),
                Plane(dest.duplicate().apply { position(1) }, 4, 2),
                Plane(dest, 4, 2),
            ),
            2, 2,
        )
        assertArrayEquals(byteArrayOf(18, 19, 0, 26, 27, 0), luma.array())
        assertArrayEquals(byteArrayOf(111, 110, 0, 0), dest.array())
        assertEquals(0, y.position())
    }

    @Test fun avcRestoresLengthsAndRecognizesBothParameterSetsAfterMetadata() {
        val raw = byteArrayOf(0, 0, 0, 2, 6, 90, 0, 0, 0, 2, 103, 4, 0, 0, 0, 2, 104, 11)
        val annex = requireNotNull(Avc.annexB(raw))
        assertTrue(Avc.hasParameters(annex))
        assertEquals(1, annex[3].toInt())
        assertEquals(1, annex[9].toInt())
        assertEquals(1, annex[15].toInt())
        assertSame(annex, Avc.annexB(annex))
        assertFalse(Avc.hasParameters(annex.copyOf(12)))
        assertNull(Avc.annexB(raw.copyOf(raw.size - 1)))
        assertNull(Avc.annexB(byteArrayOf(-1, -1, -1, -1)))
    }
}
