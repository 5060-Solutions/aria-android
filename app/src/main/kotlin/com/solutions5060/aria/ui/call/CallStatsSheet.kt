package com.solutions5060.aria.ui.call

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.solutions5060.aria.BuildConfig
import com.solutions5060.aria.R
import com.solutions5060.aria.service.NetworkSnapshot
import com.solutions5060.aria.ui.components.AriaButton
import com.solutions5060.aria.ui.components.AriaButtonStyle
import com.solutions5060.aria.ui.components.AriaIcon
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.AriaShapes
import com.solutions5060.aria.ui.theme.LocalAriaColors
import com.solutions5060.aria.ui.theme.Sizes
import com.solutions5060.aria.ui.theme.Spacing
import kotlinx.coroutines.delay
import uniffi.aria_mobile.CallStats
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/** Test tags of the in-call stats sheet. */
object CallStatsTags {
    const val SHEET = "call_stats_sheet"
    const val WAITING = "call_stats_waiting"
    const val COPY = "call_stats_copy"

    fun row(row: StatsRow) = "call_stats_row_${row.name.lowercase()}"

    fun hint(hint: StatsHint) = "call_stats_hint_${hint.id}"
}

/**
 * The live stats behind the capsule's quality bars, for when a call sounds
 * wrong: plain-language warnings first, then every figure the phone measures,
 * and "Copy stats" for support. [stats] is re-read about once a second while
 * the call screen is up, so the sheet follows the call as it changes.
 */
@Composable
internal fun CallStatsSheet(
    stats: CallStats?,
    recentMicGaps: ULong?,
    device: DeviceConditions,
    network: NetworkSnapshot?,
    durationSeconds: Long,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    val networkKind = NetworkKind.of(network)
    CallSheet(title = stringResource(R.string.call_stats_title), onDismiss = onDismiss) {
        if (stats == null) {
            Text(
                stringResource(R.string.call_stats_waiting),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(CallStatsTags.WAITING),
            )
            return@CallSheet
        }
        // Scrolls on short and landscape screens; Copy stays below it.
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .testTag(CallStatsTags.SHEET),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            val hints = CallStatsModel.hints(stats, recentMicGaps, device)
            // Always composed, so hints are read out as they appear, not only when the sheet opens.
            Column(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                hints.forEach { HintCard(it) }
            }
            Surface(shape = AriaShapes.card, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(horizontal = Spacing.md)) {
                    val rows = StatsRow.entries
                    rows.forEachIndexed { i, row ->
                        StatRow(
                            row = row,
                            value = rowValue(row, stats, networkKind, durationSeconds),
                            warn = CallStatsModel.warns(row, stats, hints),
                            last = i == rows.lastIndex,
                        )
                    }
                }
            }
            Text(
                stringResource(R.string.call_stats_footnote),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AriaButton(
            text = stringResource(if (copied) R.string.call_stats_copied else R.string.call_stats_copy),
            onClick = {
                copyStats(
                    context,
                    CallStatsModel.snapshot(
                        stats = stats,
                        recentMicGaps = recentMicGaps,
                        device = device,
                        network = networkKind,
                        durationSeconds = durationSeconds,
                        takenAt = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString(),
                        appVersion = BuildConfig.VERSION_NAME,
                        androidVersion = android.os.Build.VERSION.RELEASE,
                    ),
                )
                copied = true
            },
            icon = if (copied) AriaIcons.Check else AriaIcons.Copy,
            style = AriaButtonStyle.Standard,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Spacing.xs)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(CallStatsTags.COPY),
        )
    }
}

@Composable
private fun rowValue(row: StatsRow, stats: CallStats, network: NetworkKind, durationSeconds: Long): String {
    val notMeasured = stringResource(R.string.call_stats_not_measured)
    val measuring = stringResource(R.string.call_stats_measuring)
    return when (row) {
        StatsRow.QUALITY -> {
            val quality = CallQuality.of(stats)
            val label = stringResource(qualityLabelRes(quality))
            stats.mos?.let { stringResource(R.string.call_stats_quality_mos, label, CallStatsModel.mos(it)) } ?: label
        }
        StatsRow.CODEC -> stringResource(R.string.call_stats_codec_value, codecDisplayName(stats.codec), CallStatsModel.kilohertz(stats.clockRate))
        StatsRow.ENCRYPTED -> stringResource(if (stats.encrypted) R.string.call_stats_yes else R.string.call_stats_no)
        StatsRow.LOSS_IN -> stringResource(
            R.string.call_stats_loss_in_value,
            CallStatsModel.percent(stats.recentLossPercent),
            CallStatsModel.percent(stats.lossPercent),
        )
        // The core has no RTCP: the far end's view of our audio is never reported.
        StatsRow.LOSS_OUT -> notMeasured
        StatsRow.JITTER -> stringResource(R.string.call_stats_ms, CallStatsModel.millis(stats.jitterMs))
        StatsRow.PACKET_RATE -> stringResource(
            R.string.call_stats_packet_rate_value,
            stats.sentPerSecond?.let { CallStatsModel.rate(it) } ?: measuring,
            stats.receivedPerSecond?.let { CallStatsModel.rate(it) } ?: measuring,
        )
        StatsRow.MIC_GAPS -> stringResource(
            R.string.call_stats_mic_gaps_value,
            CallStatsModel.count(stats.micGaps),
            CallStatsModel.count(stats.packetsSent),
        )
        StatsRow.DEVICE_LOAD -> {
            val load = stringResource(if (stats.heavyLoad) R.string.call_stats_device_busy else R.string.call_stats_device_normal)
            val late = CallStatsModel.count(stats.lateSends)
            stats.cpuPercent?.let {
                stringResource(R.string.call_stats_device_load_value, load, late, CallStatsModel.cpu(it))
            } ?: stringResource(R.string.call_stats_device_load_value_no_cpu, load, late)
        }
        StatsRow.LAST_PACKET -> CallStatsModel.sinceLastPacket(stats.msSinceLastPacket)?.let { (value, seconds) ->
            stringResource(if (seconds) R.string.call_stats_seconds_ago else R.string.call_stats_ms_ago, value)
        } ?: stringResource(R.string.call_stats_none_yet)
        StatsRow.ROUND_TRIP -> stats.rttMs?.let { stringResource(R.string.call_stats_ms, CallStatsModel.millis(it)) } ?: notMeasured
        StatsRow.NETWORK -> stringResource(
            when (network) {
                NetworkKind.WIFI -> R.string.ui_connection_wifi
                NetworkKind.CELLULAR -> R.string.ui_connection_cellular
                NetworkKind.ETHERNET -> R.string.ui_connection_ethernet
                NetworkKind.OFFLINE -> R.string.ui_connection_offline
                NetworkKind.OTHER -> R.string.call_stats_network_other
            },
        )
        StatsRow.MEDIA_SERVER -> stats.remoteAddress
        StatsRow.DURATION -> CallStatsModel.duration(durationSeconds)
    }
}

private fun rowLabelRes(row: StatsRow): Int = when (row) {
    StatsRow.QUALITY -> R.string.call_stats_row_quality
    StatsRow.CODEC -> R.string.call_stats_row_codec
    StatsRow.ENCRYPTED -> R.string.call_stats_row_encrypted
    StatsRow.LOSS_IN -> R.string.call_stats_row_loss_in
    StatsRow.LOSS_OUT -> R.string.call_stats_row_loss_out
    StatsRow.JITTER -> R.string.call_stats_row_jitter
    StatsRow.PACKET_RATE -> R.string.call_stats_row_packet_rate
    StatsRow.MIC_GAPS -> R.string.call_stats_row_mic_gaps
    StatsRow.DEVICE_LOAD -> R.string.call_stats_row_device_load
    StatsRow.LAST_PACKET -> R.string.call_stats_row_last_packet
    StatsRow.ROUND_TRIP -> R.string.call_stats_row_round_trip
    StatsRow.NETWORK -> R.string.call_stats_row_network
    StatsRow.MEDIA_SERVER -> R.string.call_stats_row_media_server
    StatsRow.DURATION -> R.string.call_stats_row_duration
}

private fun hintRes(hint: StatsHint): Int = when (hint) {
    StatsHint.NO_AUDIO -> R.string.call_stats_hint_no_audio
    StatsHint.HIGH_LOSS -> R.string.call_stats_hint_high_loss
    StatsHint.UNSTEADY -> R.string.call_stats_hint_unsteady
    StatsHint.POOR_QUALITY -> R.string.call_stats_hint_poor_quality
    StatsHint.SLOW_SEND -> R.string.call_stats_hint_slow_send
    StatsHint.AUDIO_PAUSED -> R.string.call_stats_hint_audio_paused
    StatsHint.MIC_GAPS -> R.string.call_stats_hint_mic_gaps
    StatsHint.NOT_ENCRYPTED -> R.string.call_stats_hint_not_encrypted
    StatsHint.HEAVY_LOAD -> R.string.call_stats_hint_heavy_load
    StatsHint.DEVICE_HOT -> R.string.call_stats_hint_device_hot
    StatsHint.BATTERY_SAVER -> R.string.call_stats_hint_battery_saver
}

/** The label of a quality rating, as the capsule and the sheet show it. */
internal fun qualityLabelRes(q: CallQuality): Int = when (q) {
    CallQuality.Good -> R.string.ui_call_quality_good
    CallQuality.Fair -> R.string.ui_call_quality_fair
    CallQuality.Poor -> R.string.ui_call_quality_poor
    CallQuality.Unknown -> R.string.call_stats_quality_unknown
}

/**
 * One warning, amber like the unencrypted capsule; [StatsHint.AUDIO_PAUSED]
 * and [StatsHint.BATTERY_SAVER] are information, in neutral colors.
 */
@Composable
private fun HintCard(hint: StatsHint) {
    val aria = LocalAriaColors.current
    val info = hint == StatsHint.AUDIO_PAUSED || hint == StatsHint.BATTERY_SAVER
    Surface(
        shape = AriaShapes.card,
        color = if (info) MaterialTheme.colorScheme.surfaceContainerHigh else aria.warningContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(CallStatsTags.hint(hint)),
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AriaIcon(
                when (hint) {
                    StatsHint.NOT_ENCRYPTED -> AriaIcons.NotSecure
                    StatsHint.AUDIO_PAUSED, StatsHint.BATTERY_SAVER -> AriaIcons.Info
                    else -> AriaIcons.Error
                },
                contentDescription = null,
                tint = if (info) MaterialTheme.colorScheme.onSurfaceVariant else aria.warning,
            )
            Text(
                stringResource(hintRes(hint)),
                style = MaterialTheme.typography.bodyLarge,
                color = if (info) MaterialTheme.colorScheme.onSurface else aria.onWarningContainer,
            )
        }
    }
}

/** A plain label and its value; the value wraps rather than truncates, and turns amber past its threshold. */
@Composable
private fun StatRow(row: StatsRow, value: String, warn: Boolean, last: Boolean) {
    val valueColor: Color = if (warn) LocalAriaColors.current.warning else MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = Sizes.listRow)
                .padding(vertical = Spacing.xs)
                .semantics(mergeDescendants = true) {}
                .testTag(CallStatsTags.row(row)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(stringResource(rowLabelRes(row)), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(
                value,
                style = MaterialTheme.typography.bodyLarge,
                color = valueColor,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
        if (!last) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

private fun copyStats(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("Aria call stats", text))
}
