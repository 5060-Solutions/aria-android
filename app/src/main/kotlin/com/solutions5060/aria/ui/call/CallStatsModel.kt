package com.solutions5060.aria.ui.call

import com.solutions5060.aria.service.NetTransport
import com.solutions5060.aria.service.NetworkSnapshot
import uniffi.aria_mobile.CallStats
import java.util.Locale

/** The kind of network the phone is on, for the stats sheet. */
enum class NetworkKind {
    WIFI,
    CELLULAR,
    ETHERNET,
    OTHER,
    OFFLINE,
    ;

    companion object {
        /** Wi-Fi first, as Android prefers it when both are up; a VPN alone reads as "Other". */
        fun of(network: NetworkSnapshot?): NetworkKind = when {
            network == null -> OTHER
            !network.online -> OFFLINE
            NetTransport.WIFI in network.transports -> WIFI
            NetTransport.CELLULAR in network.transports -> CELLULAR
            NetTransport.ETHERNET in network.transports -> ETHERNET
            else -> OTHER
        }
    }
}

/**
 * What the phone reports about itself, read alongside each `call_stats`:
 * conditions that can make the phone too slow for clean audio. Null means not
 * known (an older Android, or not read yet). These only add hints; the core's
 * quality rating stays the one source for the bars and the Quality row.
 */
data class DeviceConditions(
    /** `PowerManager.getCurrentThermalStatus()` (API 29+), 0 (none) to 6 (shutdown); null below API 29. */
    val thermalStatus: Int? = null,
    /** `PowerManager.isPowerSaveMode`: Battery Saver is on. */
    val batterySaver: Boolean? = null,
) {
    /** At or past `THERMAL_STATUS_SEVERE`: the phone throttles itself to cool down. */
    val hot: Boolean get() = (thermalStatus ?: -1) >= CallStatsModel.SEVERE_THERMAL_STATUS

    companion object {
        val UNKNOWN = DeviceConditions()
    }
}

/**
 * A plain-language warning shown above the stats when a figure crosses its
 * threshold. [id] is stable (support reads it in the copied stats and tests
 * tag by it), so renaming a constant does not change it.
 */
enum class StatsHint(val id: String) {
    /**
     * No audio has ever arrived: the core rates a call Poor with no MOS when
     * nothing has come in 3 s into the call (`ms_since_last_packet` is still
     * null then). Not on hold.
     */
    NO_AUDIO("no_audio"),

    /** Recent incoming loss at or above [CallStatsModel.HIGH_LOSS_PERCENT], not on hold. */
    HIGH_LOSS("high_loss"),

    /** Jitter at or above [CallStatsModel.HIGH_JITTER_MS], not on hold. */
    UNSTEADY("unsteady"),

    /**
     * The core rates the call Poor from its MOS, but neither recent loss nor
     * jitter has crossed its own threshold (the E-model already calls about
     * 1.4% loss poor, below [CallStatsModel.HIGH_LOSS_PERCENT]). A Poor rating
     * never shows without a hint that says why.
     */
    POOR_QUALITY("poor_quality"),

    /** Fewer than [CallStatsModel.SLOW_SEND_PER_SECOND] packets a second going out. */
    SLOW_SEND("slow_send"),

    /** At least [CallStatsModel.MIC_GAPS_RECENT] frames went out as silence over the last few seconds. */
    MIC_GAPS("mic_gaps"),

    /**
     * Audio flowed, then nothing for [CallStatsModel.NO_AUDIO_MS]. The core
     * rates this Unknown, not Poor: the far end may be silent (VAD/DTX),
     * muted or holding the call. Shown as information, not as a fault.
     */
    AUDIO_PAUSED("audio_paused"),

    /** SRTP is not in use. */
    NOT_ENCRYPTED("not_encrypted"),

    /**
     * The core's `heavy_load`: the phone woke the 20 ms send slots late often
     * over the last few seconds (busy or throttled), so audio may break up.
     * Not on hold.
     */
    HEAVY_LOAD("heavy_load"),

    /** The thermal status is severe or worse ([DeviceConditions.hot]): the phone slows itself down. */
    DEVICE_HOT("device_hot"),

    /** Battery Saver is on; it can slow the phone and delay its network. Information, not a fault. */
    BATTERY_SAVER("battery_saver"),
}

/** The rows of the stats sheet, in order. */
enum class StatsRow {
    QUALITY,
    CODEC,
    ENCRYPTED,
    LOSS_IN,
    LOSS_OUT,
    JITTER,
    PACKET_RATE,
    LAST_PACKET,
    MIC_GAPS,
    DEVICE_LOAD,
    ROUND_TRIP,
    NETWORK,
    MEDIA_SERVER,
    DURATION,
}

/**
 * What the in-call stats sheet shows, from one `call_stats` reading: the
 * hints, the formatted numbers and the plain-text snapshot for support. Pure
 * (no Android or Compose types), so it is unit-tested; the sheet only maps
 * these values to localized labels.
 *
 * Everything comes from this device's own view of the RTP. The mobile core has
 * no RTCP, so loss of our audio at the far end and the round-trip time are
 * never known: those rows say "Not measured" rather than show a guess.
 */
object CallStatsModel {
    const val HIGH_LOSS_PERCENT = 2.0
    const val HIGH_JITTER_MS = 30.0
    const val NO_AUDIO_MS = 3_000uL
    const val SLOW_SEND_PER_SECOND = 45.0

    /** `PowerManager.THERMAL_STATUS_SEVERE`, kept here so the model stays free of Android types. */
    const val SEVERE_THERMAL_STATUS = 3

    /** Silent frames (20 ms each) within [MicGapWindow.WINDOW_MS] that count as dropping out: 100 ms of missing mic audio. */
    const val MIC_GAPS_RECENT = 5uL

    /**
     * The warnings that apply to [stats], most serious first. [recentMicGaps]
     * is how many mic gaps the last few seconds added ([MicGapWindow]); null
     * until there is a window to judge. [device] adds the phone's own
     * conditions; it never changes the quality rating.
     */
    fun hints(
        stats: CallStats,
        recentMicGaps: ULong? = null,
        device: DeviceConditions = DeviceConditions.UNKNOWN,
    ): List<StatsHint> = buildList {
        val live = !stats.onHold
        val silentFor = stats.msSinceLastPacket
        // Poor without a MOS is the core's "no audio ever arrived, 3 s into the
        // call", while ms_since_last_packet is still null.
        val nothingYet = stats.quality == uniffi.aria_mobile.CallQuality.POOR && stats.mos == null
        if (live && nothingYet) add(StatsHint.NO_AUDIO)
        // On hold the core freezes loss and jitter: the last values say nothing about now.
        if (live && stats.recentLossPercent >= HIGH_LOSS_PERCENT) add(StatsHint.HIGH_LOSS)
        if (live && stats.jitterMs >= HIGH_JITTER_MS) add(StatsHint.UNSTEADY)
        val explained = StatsHint.NO_AUDIO in this || StatsHint.HIGH_LOSS in this || StatsHint.UNSTEADY in this
        if (live && stats.quality == uniffi.aria_mobile.CallQuality.POOR && !explained) add(StatsHint.POOR_QUALITY)
        val sent = stats.sentPerSecond
        if (live && sent != null && sent < SLOW_SEND_PER_SECOND) add(StatsHint.SLOW_SEND)
        if (live && recentMicGaps != null && recentMicGaps >= MIC_GAPS_RECENT) add(StatsHint.MIC_GAPS)
        if (live && !nothingYet && silentFor != null && silentFor >= NO_AUDIO_MS) add(StatsHint.AUDIO_PAUSED)
        if (!stats.encrypted) add(StatsHint.NOT_ENCRYPTED)
        // The phone itself: after the network and the call's own faults.
        if (live && stats.heavyLoad) add(StatsHint.HEAVY_LOAD)
        if (device.hot) add(StatsHint.DEVICE_HOT)
        if (device.batterySaver == true) add(StatsHint.BATTERY_SAVER)
    }

    /** Whether a row's figure crossed its warning threshold, for an amber value. */
    fun warns(
        row: StatsRow,
        stats: CallStats,
        recentMicGaps: ULong? = null,
        device: DeviceConditions = DeviceConditions.UNKNOWN,
    ): Boolean = warns(row, stats, hints(stats, recentMicGaps, device))

    /** [warns] with the [hints] already worked out, so the sheet computes them once per read. */
    fun warns(row: StatsRow, stats: CallStats, hints: List<StatsHint>): Boolean {
        return when (row) {
            StatsRow.QUALITY -> CallQuality.of(stats) == CallQuality.Poor
            StatsRow.LAST_PACKET -> StatsHint.NO_AUDIO in hints
            StatsRow.ENCRYPTED -> StatsHint.NOT_ENCRYPTED in hints
            StatsRow.LOSS_IN -> StatsHint.HIGH_LOSS in hints
            StatsRow.JITTER -> StatsHint.UNSTEADY in hints
            StatsRow.PACKET_RATE -> StatsHint.SLOW_SEND in hints || StatsHint.NO_AUDIO in hints
            StatsRow.MIC_GAPS -> StatsHint.MIC_GAPS in hints
            StatsRow.DEVICE_LOAD -> StatsHint.HEAVY_LOAD in hints || StatsHint.DEVICE_HOT in hints
            else -> false
        }
    }

    /** "0.4" for a percentage: one decimal, the locale's separator. */
    fun percent(value: Double, locale: Locale = Locale.getDefault()): String = "%.1f".format(locale, value)

    /** "3.2" for milliseconds of jitter. */
    fun millis(value: Double, locale: Locale = Locale.getDefault()): String = "%.1f".format(locale, value)

    /** "4.3" for an estimated MOS. */
    fun mos(value: Double, locale: Locale = Locale.getDefault()): String = "%.1f".format(locale, value)

    /** "50" packets a second. */
    fun rate(value: Double, locale: Locale = Locale.getDefault()): String = "%.0f".format(locale, value)

    /**
     * How long ago the last packet arrived, split so the sheet can pick its
     * unit: milliseconds under a second ("320"), else seconds with one
     * decimal ("4.2"). Null while nothing has arrived.
     */
    fun sinceLastPacket(ms: ULong?, locale: Locale = Locale.getDefault()): Pair<String, Boolean>? = when {
        ms == null -> null
        ms < 1_000uL -> ms.toString() to false
        else -> "%.1f".format(locale, ms.toDouble() / 1_000.0) to true
    }

    /** "34" for the app's CPU use, in percent of one core (can pass 100 on several cores). */
    fun cpu(value: Double, locale: Locale = Locale.getDefault()): String = "%.0f".format(locale, value)

    /** "6,120": a count with the locale's grouping. */
    fun count(value: ULong, locale: Locale = Locale.getDefault()): String = "%,d".format(locale, value.toLong())

    /** "48 kHz" style sample rate: kilohertz without trailing zeros ("8", "16", "48"). */
    fun kilohertz(clockRate: UInt): String {
        val khz = clockRate.toDouble() / 1000.0
        return if (khz % 1.0 == 0.0) khz.toLong().toString() else "%.1f".format(Locale.ROOT, khz)
    }

    /** The call timer's "mm:ss", or "h:mm:ss" past an hour. */
    fun duration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        return if (s >= 3_600) {
            "%d:%02d:%02d".format(Locale.ROOT, s / 3_600, (s % 3_600) / 60, s % 60)
        } else {
            "%02d:%02d".format(Locale.ROOT, s / 60, s % 60)
        }
    }

    /**
     * The plain-text snapshot "Copy stats" puts on the clipboard for support:
     * every row with its raw numbers, the hints, when it was taken and the app
     * version. English, like the diagnostics report, so support reads it as is.
     */
    fun snapshot(
        stats: CallStats,
        recentMicGaps: ULong?,
        device: DeviceConditions,
        network: NetworkKind,
        durationSeconds: Long,
        takenAt: String,
        appVersion: String,
        androidVersion: String,
    ): String = buildString {
        val r = Locale.ROOT
        fun f1(v: Double) = "%.1f".format(r, v)
        fun f2(v: Double) = "%.2f".format(r, v)
        appendLine("Aria call stats")
        appendLine("Taken: $takenAt")
        appendLine("App: Aria $appVersion (Android $androidVersion)")
        appendLine("Call ID: ${stats.callId}")
        appendLine("Quality: ${CallQuality.of(stats).name}${stats.mos?.let { "; MOS ${f2(it)} (estimated)" } ?: ""}")
        appendLine("Codec: ${stats.codec} @ ${stats.clockRate} Hz")
        appendLine("Encrypted: ${if (stats.encrypted) "yes (SRTP)" else "no"}")
        appendLine("On hold: ${if (stats.onHold) "yes" else "no"}")
        appendLine(
            "Packet loss in: recent ${f2(stats.recentLossPercent)}%, whole call ${f2(stats.lossPercent)}% " +
                "(${stats.packetsLost} lost of ${stats.packetsExpected} expected)",
        )
        appendLine("Packet loss out: not measured (no RTCP)")
        appendLine("Jitter: ${f1(stats.jitterMs)} ms")
        appendLine("Packets sent: ${stats.packetsSent} (${stats.bytesSent} bytes)")
        appendLine("Packets received: ${stats.packetsReceived} (${stats.bytesReceived} bytes)")
        appendLine(
            "Packets per second: sent ${stats.sentPerSecond?.let(::f1) ?: "measuring"}, " +
                "received ${stats.receivedPerSecond?.let(::f1) ?: "measuring"}",
        )
        appendLine(
            "Mic gaps: ${stats.micGaps} silent frames of ${stats.packetsSent} sent; " +
                "last ${MicGapWindow.WINDOW_MS / 1_000} s: ${recentMicGaps ?: "measuring"}",
        )
        appendLine("Last packet: ${stats.msSinceLastPacket?.let { "$it ms ago" } ?: "none yet"}")
        appendLine(
            "Device load: ${if (stats.heavyLoad) "busy" else "normal"}; late sends ${stats.lateSends}; " +
                "app CPU ${stats.cpuPercent?.let { "${f1(it)}% of one core" } ?: "not measured"}",
        )
        appendLine(
            "Thermal status: ${device.thermalStatus?.let { "$it${if (device.hot) " (severe or worse)" else ""}" } ?: "not known"}",
        )
        appendLine("Battery Saver: ${when (device.batterySaver) { true -> "on"; false -> "off"; null -> "not known" }}")
        appendLine("Round trip: ${stats.rttMs?.let { "${f1(it)} ms" } ?: "not measured (no RTCP)"}")
        appendLine("Network: ${networkName(network)}")
        appendLine("Media server: ${stats.remoteAddress} (local port ${stats.localPort})")
        appendLine("Call duration: ${duration(durationSeconds)}")
        val hints = hints(stats, recentMicGaps, device)
        append("Warnings: ${if (hints.isEmpty()) "none" else hints.joinToString(", ") { it.id }}")
    }

    private fun networkName(kind: NetworkKind): String = when (kind) {
        NetworkKind.WIFI -> "Wi-Fi"
        NetworkKind.CELLULAR -> "Cellular"
        NetworkKind.ETHERNET -> "Ethernet"
        NetworkKind.OTHER -> "Other"
        NetworkKind.OFFLINE -> "Offline"
    }
}

/**
 * Keeps the core's `heavy_load` up for [HOLD_ON_MS] after the last read that
 * reported it. The flag comes from a rate over a few seconds and can cross
 * its threshold back and forth between reads; held, the busy hint and the
 * Device load row do not flicker. Not thread-safe: feed it from one coroutine.
 */
class HeavyLoadHold {
    private var lastBusyAt: Long? = null

    /** Records one read's [heavyLoad] at [nowMs] (a monotonic clock); returns whether the phone counts as busy. */
    fun add(nowMs: Long, heavyLoad: Boolean): Boolean {
        if (heavyLoad) lastBusyAt = nowMs
        val since = lastBusyAt ?: return false
        return nowMs - since < HOLD_ON_MS
    }

    companion object {
        const val HOLD_ON_MS = 5_000L
    }
}

/**
 * How many mic gaps (frames sent as silence) the last [WINDOW_MS] added, from
 * the `call_stats` reads fed to [add]. The core only counts gaps since the
 * call started, so a gap long ago would otherwise warn for the rest of the
 * call. Not thread-safe: feed it from one coroutine.
 */
class MicGapWindow {
    private val samples = ArrayDeque<Pair<Long, ULong>>()

    /**
     * Records [micGaps] read at [nowMs] (a monotonic clock) and returns the
     * gaps added since the oldest read in the window, or null until reads
     * span at least [MIN_SPAN_MS]. A counter that went backward (a new
     * stream) restarts the window.
     */
    fun add(nowMs: Long, micGaps: ULong): ULong? {
        if (samples.lastOrNull()?.let { micGaps < it.second } == true) samples.clear()
        samples.addLast(nowMs to micGaps)
        // Only reads inside the window: after a pause in reading (the app in the
        // background, a slow read) older gaps must not count as recent.
        while (nowMs - samples.first().first > WINDOW_MS) samples.removeFirst()
        val (oldestAt, oldest) = samples.first()
        return if (nowMs - oldestAt < MIN_SPAN_MS) null else micGaps - oldest
    }

    companion object {
        const val WINDOW_MS = 5_000L
        const val MIN_SPAN_MS = 2_000L
    }
}
