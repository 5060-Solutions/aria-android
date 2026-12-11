package com.solutions5060.aria.ui

import com.solutions5060.aria.service.NetTransport
import com.solutions5060.aria.service.NetworkSnapshot
import com.solutions5060.aria.ui.call.CallStatsModel
import com.solutions5060.aria.ui.call.DeviceConditions
import com.solutions5060.aria.ui.call.HeavyLoadHold
import com.solutions5060.aria.ui.call.MicGapWindow
import com.solutions5060.aria.ui.call.NetworkKind
import com.solutions5060.aria.ui.call.StatsHint
import com.solutions5060.aria.ui.call.StatsRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallQuality
import uniffi.aria_mobile.CallStats
import java.util.Locale

/** A healthy, encrypted Opus call; tests change only what they are about. */
object CallStatsFixtures {
    fun stats(
        quality: CallQuality = CallQuality.GOOD,
        encrypted: Boolean = true,
        onHold: Boolean = false,
        recentLoss: Double = 0.0,
        loss: Double = 0.0,
        jitter: Double = 3.0,
        sentPerSecond: Double? = 50.0,
        receivedPerSecond: Double? = 50.0,
        micGaps: ULong = 0u,
        lateSends: ULong = 0u,
        cpuPercent: Double? = 8.0,
        heavyLoad: Boolean = false,
        msSinceLastPacket: ULong? = 20u,
        rtt: Double? = null,
        mos: Double? = 4.4,
    ) = CallStats(
        callId = "call-1",
        codec = "opus",
        clockRate = 48_000u,
        encrypted = encrypted,
        onHold = onHold,
        packetsSent = 1_000u,
        packetsReceived = 990u,
        bytesSent = 80_000u,
        bytesReceived = 79_200u,
        packetsExpected = 1_000u,
        packetsLost = 10u,
        lossPercent = loss,
        recentLossPercent = recentLoss,
        jitterMs = jitter,
        sentPerSecond = sentPerSecond,
        receivedPerSecond = receivedPerSecond,
        micGaps = micGaps,
        lateSends = lateSends,
        cpuPercent = cpuPercent,
        heavyLoad = heavyLoad,
        msSinceLastPacket = msSinceLastPacket,
        rttMs = rtt,
        remoteAddress = "203.0.113.24:31204",
        localPort = 40_112u,
        mos = mos,
        quality = quality,
    )
}

class CallStatsModelTest {

    private fun s(
        quality: CallQuality = CallQuality.GOOD,
        encrypted: Boolean = true,
        onHold: Boolean = false,
        recentLoss: Double = 0.0,
        jitter: Double = 3.0,
        sentPerSecond: Double? = 50.0,
        msSinceLastPacket: ULong? = 20u,
    ) = CallStatsFixtures.stats(
        quality = quality,
        encrypted = encrypted,
        onHold = onHold,
        recentLoss = recentLoss,
        jitter = jitter,
        sentPerSecond = sentPerSecond,
        msSinceLastPacket = msSinceLastPacket,
    )

    @Test
    fun aHealthyCallHasNoHints() {
        assertEquals(emptyList<StatsHint>(), CallStatsModel.hints(s()))
    }

    @Test
    fun lossHintStartsAtTwoPercentRecentLoss() {
        assertFalse(StatsHint.HIGH_LOSS in CallStatsModel.hints(s(recentLoss = 1.99)))
        assertTrue(StatsHint.HIGH_LOSS in CallStatsModel.hints(s(recentLoss = 2.0)))
    }

    @Test
    fun jitterHintStartsAtThirtyMilliseconds() {
        assertFalse(StatsHint.UNSTEADY in CallStatsModel.hints(s(jitter = 29.9)))
        assertTrue(StatsHint.UNSTEADY in CallStatsModel.hints(s(jitter = 30.0)))
    }

    @Test
    fun audioThatStopsAfterFlowingIsAPauseNotAFault() {
        // The core rates a far end gone quiet (its hold, VAD, DTX) Unknown, not Poor.
        val paused = { ms: ULong -> CallStatsFixtures.stats(quality = CallQuality.UNKNOWN, mos = null, msSinceLastPacket = ms) }
        assertEquals(emptyList<StatsHint>(), CallStatsModel.hints(paused(2_999u)))
        assertEquals(listOf(StatsHint.AUDIO_PAUSED), CallStatsModel.hints(paused(4_000u)))
        assertEquals(emptyList<StatsHint>(), CallStatsModel.hints(s(msSinceLastPacket = 9_000u, onHold = true)))
        // Information only: no amber rows.
        StatsRow.entries.forEach { assertFalse(it.name, CallStatsModel.warns(it, paused(4_000u))) }
        // Before the first packet there is nothing to time.
        assertEquals(emptyList<StatsHint>(), CallStatsModel.hints(s(msSinceLastPacket = null)))
    }

    @Test
    fun noAudioWhenTheCoreRatesPoorWithoutAMosBeforeAnyPacket() {
        val silent = CallStatsFixtures.stats(quality = CallQuality.POOR, mos = null, msSinceLastPacket = null)
        assertTrue(StatsHint.NO_AUDIO in CallStatsModel.hints(silent))
        // Poor from loss still has a MOS: that is not "no audio".
        assertFalse(StatsHint.NO_AUDIO in CallStatsModel.hints(CallStatsFixtures.stats(quality = CallQuality.POOR, mos = 2.4)))
        assertFalse(StatsHint.NO_AUDIO in CallStatsModel.hints(CallStatsFixtures.stats(quality = CallQuality.POOR, mos = null, onHold = true)))
    }

    @Test
    fun lossAndJitterFrozenOnHoldDoNotWarn() {
        val held = CallStatsFixtures.stats(onHold = true, recentLoss = 9.0, jitter = 80.0, quality = CallQuality.UNKNOWN, mos = null)
        assertEquals(emptyList<StatsHint>(), CallStatsModel.hints(held))
    }

    @Test
    fun hintIdsAreStable() {
        assertEquals(
            listOf(
                "no_audio", "high_loss", "unsteady", "poor_quality", "slow_send", "mic_gaps", "audio_paused", "not_encrypted",
                "heavy_load", "device_hot", "battery_saver",
            ),
            StatsHint.entries.map { it.id },
        )
    }

    @Test
    fun slowSendBelowFortyFivePerSecondOnceMeasuredAndNotOnHold() {
        assertFalse(StatsHint.SLOW_SEND in CallStatsModel.hints(s(sentPerSecond = 45.0)))
        assertTrue(StatsHint.SLOW_SEND in CallStatsModel.hints(s(sentPerSecond = 44.9)))
        assertFalse(StatsHint.SLOW_SEND in CallStatsModel.hints(s(sentPerSecond = null)))
        assertFalse(StatsHint.SLOW_SEND in CallStatsModel.hints(s(sentPerSecond = 0.0, onHold = true)))
    }

    @Test
    fun micGapHintNeedsFiveRecentSilentFramesWhileLive() {
        assertFalse(StatsHint.MIC_GAPS in CallStatsModel.hints(s(), recentMicGaps = null))
        assertFalse(StatsHint.MIC_GAPS in CallStatsModel.hints(s(), recentMicGaps = 4u))
        assertTrue(StatsHint.MIC_GAPS in CallStatsModel.hints(s(), recentMicGaps = 5u))
        assertFalse(StatsHint.MIC_GAPS in CallStatsModel.hints(s(onHold = true), recentMicGaps = 50u))
    }

    @Test
    fun heavyLoadHoldsOnForFiveSecondsAfterTheLastBusyRead() {
        val h = HeavyLoadHold()
        assertFalse(h.add(0, false))
        assertTrue(h.add(1_000, true))
        // The core's flag drops between reads: still busy.
        assertTrue(h.add(2_000, false))
        assertTrue(h.add(5_999, false))
        assertFalse(h.add(6_000, false))
        // Busy again restarts the hold.
        assertTrue(h.add(7_000, true))
        assertTrue(h.add(11_000, false))
        assertFalse(h.add(12_000, false))
    }

    @Test
    fun micGapWindowCountsOnlyTheLastFewSeconds() {
        val w = MicGapWindow()
        assertNull(w.add(0, 100u))
        assertNull(w.add(1_000, 100u))
        // Two seconds of reads: the old gaps do not count, only what was added.
        assertEquals(0uL, w.add(2_000, 100u))
        assertEquals(10uL, w.add(3_000, 110u))
        assertEquals(10uL, w.add(5_000, 110u))
        // Past five seconds the reads before the burst age out.
        assertEquals(10uL, w.add(6_000, 110u))
        assertEquals(10uL, w.add(7_000, 110u))
        assertEquals(0uL, w.add(9_000, 110u))
    }

    @Test
    fun micGapWindowForgetsGapsFromAPauseInReading() {
        val w = MicGapWindow()
        w.add(0, 100u)
        w.add(1_000, 100u)
        // A minute in the background: the gaps it added are not "recent".
        assertNull(w.add(60_000, 400u))
        assertNull(w.add(61_000, 400u))
        assertEquals(0uL, w.add(62_000, 400u))
    }

    @Test
    fun micGapWindowRestartsWhenTheCounterGoesBackward() {
        val w = MicGapWindow()
        w.add(0, 100u)
        w.add(2_000, 120u)
        assertNull(w.add(3_000, 5u))
        assertEquals(3uL, w.add(5_000, 8u))
    }

    @Test
    fun unencryptedCallsAreCalledOut() {
        assertEquals(listOf(StatsHint.NOT_ENCRYPTED), CallStatsModel.hints(s(encrypted = false)))
    }

    @Test
    fun hintsComeMostSeriousFirst() {
        val all = CallStatsFixtures.stats(
            encrypted = false,
            recentLoss = 9.0,
            jitter = 80.0,
            sentPerSecond = 20.0,
            msSinceLastPacket = 5_000u,
            heavyLoad = true,
        )
        // Poor quality is only the fallback for a Poor rating nothing else explains,
        // and no audio (none ever) and a pause (after audio flowed) exclude each other.
        assertEquals(
            StatsHint.entries - StatsHint.POOR_QUALITY - StatsHint.NO_AUDIO,
            CallStatsModel.hints(all, recentMicGaps = 20u, device = DeviceConditions(thermalStatus = 4, batterySaver = true)),
        )
    }

    @Test
    fun heavyLoadHintFollowsTheCoreWhileLive() {
        assertFalse(StatsHint.HEAVY_LOAD in CallStatsModel.hints(CallStatsFixtures.stats(lateSends = 40u)))
        assertEquals(listOf(StatsHint.HEAVY_LOAD), CallStatsModel.hints(CallStatsFixtures.stats(lateSends = 40u, heavyLoad = true)))
        // On hold no audio flows, so a busy phone cannot break it up.
        val held = CallStatsFixtures.stats(onHold = true, heavyLoad = true, quality = CallQuality.UNKNOWN, mos = null)
        assertEquals(emptyList<StatsHint>(), CallStatsModel.hints(held))
        // The row still says how busy the phone is, but only warns with the hint.
        assertTrue(CallStatsModel.warns(StatsRow.DEVICE_LOAD, CallStatsFixtures.stats(heavyLoad = true)))
        assertFalse(CallStatsModel.warns(StatsRow.DEVICE_LOAD, held))
    }

    @Test
    fun aHotPhoneWarnsFromSevereThermalStatus() {
        val hot = { status: Int? -> CallStatsModel.hints(s(), device = DeviceConditions(thermalStatus = status)) }
        assertEquals(emptyList<StatsHint>(), hot(null))
        assertEquals(emptyList<StatsHint>(), hot(0))
        assertEquals(emptyList<StatsHint>(), hot(2)) // moderate
        assertEquals(listOf(StatsHint.DEVICE_HOT), hot(3)) // severe
        assertEquals(listOf(StatsHint.DEVICE_HOT), hot(6)) // shutdown
        assertTrue(CallStatsModel.warns(StatsRow.DEVICE_LOAD, s(), device = DeviceConditions(thermalStatus = 3)))
    }

    @Test
    fun batterySaverIsANoteNotAWarning() {
        val saver = DeviceConditions(batterySaver = true)
        assertEquals(listOf(StatsHint.BATTERY_SAVER), CallStatsModel.hints(s(), device = saver))
        assertEquals(emptyList<StatsHint>(), CallStatsModel.hints(s(), device = DeviceConditions(batterySaver = false)))
        StatsRow.entries.forEach { assertFalse(it.name, CallStatsModel.warns(it, s(), device = saver)) }
    }

    @Test
    fun deviceConditionsNeverChangeTheRating() {
        val device = DeviceConditions(thermalStatus = 5, batterySaver = true)
        val busy = CallStatsFixtures.stats(heavyLoad = true, lateSends = 300u, cpuPercent = 140.0)
        assertEquals(com.solutions5060.aria.ui.call.CallQuality.Good, com.solutions5060.aria.ui.call.CallQuality.of(busy))
        assertFalse(CallStatsModel.warns(StatsRow.QUALITY, busy, device = device))
        // A Poor rating is still explained by the core's own figures, not by the phone.
        val poor = CallStatsFixtures.stats(quality = CallQuality.POOR, mos = 3.4, recentLoss = 1.5, heavyLoad = true)
        assertEquals(
            listOf(StatsHint.POOR_QUALITY, StatsHint.HEAVY_LOAD, StatsHint.DEVICE_HOT, StatsHint.BATTERY_SAVER),
            CallStatsModel.hints(poor, device = device),
        )
    }

    @Test
    fun poorRatingAlwaysComesWithAHint() {
        // The E-model calls about 1.4% loss poor, below the high-loss threshold.
        val poor = CallStatsFixtures.stats(quality = CallQuality.POOR, mos = 3.4, recentLoss = 1.5)
        assertEquals(listOf(StatsHint.POOR_QUALITY), CallStatsModel.hints(poor))
        // When loss or jitter already explains it, no second hint.
        val lossy = CallStatsFixtures.stats(quality = CallQuality.POOR, mos = 2.4, recentLoss = 6.0)
        assertEquals(listOf(StatsHint.HIGH_LOSS), CallStatsModel.hints(lossy))
        val silent = CallStatsFixtures.stats(quality = CallQuality.POOR, mos = null, msSinceLastPacket = null)
        assertEquals(listOf(StatsHint.NO_AUDIO), CallStatsModel.hints(silent))
        // Fair and Unknown get none, and nothing on hold.
        assertEquals(emptyList<StatsHint>(), CallStatsModel.hints(CallStatsFixtures.stats(quality = CallQuality.FAIR, mos = 3.8)))
        assertEquals(emptyList<StatsHint>(), CallStatsModel.hints(CallStatsFixtures.stats(quality = CallQuality.UNKNOWN, mos = null)))
        assertEquals(emptyList<StatsHint>(), CallStatsModel.hints(CallStatsFixtures.stats(quality = CallQuality.POOR, mos = 3.4, onHold = true)))
        // A far end that paused after audio flowed: the core says Unknown, and only the pause note shows.
        val paused = CallStatsFixtures.stats(quality = CallQuality.UNKNOWN, mos = null, msSinceLastPacket = 6_000u)
        assertEquals(listOf(StatsHint.AUDIO_PAUSED), CallStatsModel.hints(paused))
    }

    @Test
    fun lastPacketShowsMillisecondsThenSeconds() {
        assertNull(CallStatsModel.sinceLastPacket(null))
        assertEquals("20" to false, CallStatsModel.sinceLastPacket(20u, Locale.US))
        assertEquals("999" to false, CallStatsModel.sinceLastPacket(999u, Locale.US))
        assertEquals("1.0" to true, CallStatsModel.sinceLastPacket(1_000u, Locale.US))
        assertEquals("4,2" to true, CallStatsModel.sinceLastPacket(4_200u, Locale.GERMANY))
        assertTrue(CallStatsModel.warns(StatsRow.LAST_PACKET, CallStatsFixtures.stats(quality = CallQuality.POOR, mos = null, msSinceLastPacket = null)))
        assertFalse(CallStatsModel.warns(StatsRow.LAST_PACKET, s(msSinceLastPacket = 2_999u)))
    }

    @Test
    fun rowsWarnWithTheirHints() {
        val bad = s(quality = CallQuality.POOR, encrypted = false, recentLoss = 5.0, jitter = 40.0, sentPerSecond = 30.0)
        listOf(StatsRow.QUALITY, StatsRow.ENCRYPTED, StatsRow.LOSS_IN, StatsRow.JITTER, StatsRow.PACKET_RATE, StatsRow.MIC_GAPS)
            .forEach { assertTrue(it.name, CallStatsModel.warns(it, bad, recentMicGaps = 9u)) }
        assertFalse(CallStatsModel.warns(StatsRow.DEVICE_LOAD, bad, recentMicGaps = 9u))
        listOf(StatsRow.LOSS_OUT, StatsRow.ROUND_TRIP, StatsRow.NETWORK, StatsRow.MEDIA_SERVER, StatsRow.DURATION, StatsRow.CODEC)
            .forEach { assertFalse(it.name, CallStatsModel.warns(it, bad, recentMicGaps = 9u)) }
        StatsRow.entries.forEach { assertFalse(it.name, CallStatsModel.warns(it, s())) }
    }

    @Test
    fun numbersFollowTheLocale() {
        assertEquals("0.4", CallStatsModel.percent(0.42, Locale.US))
        assertEquals("0,4", CallStatsModel.percent(0.42, Locale.GERMANY))
        assertEquals("3.2", CallStatsModel.millis(3.24, Locale.US))
        assertEquals("4.3", CallStatsModel.mos(4.31, Locale.US))
        assertEquals("50", CallStatsModel.rate(49.8, Locale.US))
        assertEquals("6,120", CallStatsModel.count(6_120u, Locale.US))
        assertEquals("35", CallStatsModel.cpu(34.6, Locale.US))
        assertEquals("140", CallStatsModel.cpu(140.2, Locale.GERMANY))
        assertEquals("6.120", CallStatsModel.count(6_120u, Locale.GERMANY))
    }

    @Test
    fun kilohertzAndDuration() {
        assertEquals("48", CallStatsModel.kilohertz(48_000u))
        assertEquals("8", CallStatsModel.kilohertz(8_000u))
        assertEquals("22.1", CallStatsModel.kilohertz(22_050u))
        assertEquals("00:00", CallStatsModel.duration(-5))
        assertEquals("12:34", CallStatsModel.duration(754))
        assertEquals("1:02:03", CallStatsModel.duration(3_723))
    }

    @Test
    fun networkKindPrefersWifiThenCellularThenEthernet() {
        assertEquals(NetworkKind.OTHER, NetworkKind.of(null))
        assertEquals(NetworkKind.OFFLINE, NetworkKind.of(NetworkSnapshot(online = false, transports = setOf(NetTransport.WIFI))))
        assertEquals(NetworkKind.WIFI, NetworkKind.of(NetworkSnapshot(transports = setOf(NetTransport.CELLULAR, NetTransport.WIFI))))
        assertEquals(NetworkKind.CELLULAR, NetworkKind.of(NetworkSnapshot(transports = setOf(NetTransport.CELLULAR, NetTransport.VPN))))
        assertEquals(NetworkKind.ETHERNET, NetworkKind.of(NetworkSnapshot(transports = setOf(NetTransport.ETHERNET))))
        assertEquals(NetworkKind.OTHER, NetworkKind.of(NetworkSnapshot(transports = setOf(NetTransport.VPN))))
    }

    @Test
    fun snapshotHasEveryRowWithRawNumbers() {
        val text = CallStatsModel.snapshot(
            stats = CallStatsFixtures.stats(
                recentLoss = 2.5,
                loss = 1.25,
                jitter = 31.0,
                mos = 3.71,
                quality = CallQuality.FAIR,
                micGaps = 7u,
                lateSends = 42u,
                cpuPercent = 61.2,
                heavyLoad = true,
            ),
            recentMicGaps = 2u,
            device = DeviceConditions(thermalStatus = 3, batterySaver = true),
            network = NetworkKind.CELLULAR,
            durationSeconds = 754,
            takenAt = "2026-12-11T10:15:30-07:00",
            appVersion = "1.4.0",
            androidVersion = "16",
        )
        listOf(
            "Taken: 2026-12-11T10:15:30-07:00",
            "App: Aria 1.4.0 (Android 16)",
            "Call ID: call-1",
            "Quality: Fair; MOS 3.71 (estimated)",
            "Codec: opus @ 48000 Hz",
            "Encrypted: yes (SRTP)",
            "On hold: no",
            "Packet loss in: recent 2.50%, whole call 1.25% (10 lost of 1000 expected)",
            "Packet loss out: not measured (no RTCP)",
            "Jitter: 31.0 ms",
            "Packets sent: 1000 (80000 bytes)",
            "Packets received: 990 (79200 bytes)",
            "Packets per second: sent 50.0, received 50.0",
            "Mic gaps: 7 silent frames of 1000 sent; last 5 s: 2",
            "Last packet: 20 ms ago",
            "Device load: busy; late sends 42; app CPU 61.2% of one core",
            "Thermal status: 3 (severe or worse)",
            "Battery Saver: on",
            "Round trip: not measured (no RTCP)",
            "Network: Cellular",
            "Media server: 203.0.113.24:31204 (local port 40112)",
            "Call duration: 12:34",
            "Warnings: high_loss, unsteady, heavy_load, device_hot, battery_saver",
        ).forEach { assertTrue("missing: $it\n$text", text.lines().contains(it)) }
    }

    @Test
    fun snapshotBeforeRatesAndPackets() {
        val text = CallStatsModel.snapshot(
            stats = CallStatsFixtures.stats(
                sentPerSecond = null,
                receivedPerSecond = null,
                msSinceLastPacket = null,
                mos = null,
                quality = CallQuality.UNKNOWN,
                rtt = 48.0,
                cpuPercent = null,
            ),
            recentMicGaps = null,
            device = DeviceConditions.UNKNOWN,
            network = NetworkKind.WIFI,
            durationSeconds = 0,
            takenAt = "t",
            appVersion = "v",
            androidVersion = "a",
        )
        assertTrue(text, text.contains("Quality: Unknown\n"))
        assertTrue(text, text.contains("Packets per second: sent measuring, received measuring"))
        assertTrue(text, text.contains("Last packet: none yet"))
        assertTrue(text, text.contains("Round trip: 48.0 ms"))
        assertTrue(text, text.contains("last 5 s: measuring"))
        assertTrue(text, text.contains("Device load: normal; late sends 0; app CPU not measured\n"))
        assertTrue(text, text.contains("Thermal status: not known\n"))
        assertTrue(text, text.contains("Battery Saver: not known\n"))
        assertTrue(text, text.endsWith("Warnings: none"))
    }
}
