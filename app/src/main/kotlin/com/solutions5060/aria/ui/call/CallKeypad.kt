package com.solutions5060.aria.ui.call

import android.media.AudioManager
import android.media.ToneGenerator
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.solutions5060.aria.R
import com.solutions5060.aria.ui.components.DialKey
import com.solutions5060.aria.ui.dialer.DtmfTones
import com.solutions5060.aria.ui.theme.AriaType
import com.solutions5060.aria.ui.theme.Sizes
import com.solutions5060.aria.ui.theme.Spacing

/** Test tags of the in-call keypad. */
object KeypadTags {
    const val PANEL = "call_keypad"
    const val SENT = "call_keypad_sent"
    const val HIDE = "call_keypad_hide"
}

/** The keys, row by row. */
internal val KeypadRows = listOf(
    listOf("1", "2", "3"),
    listOf("4", "5", "6"),
    listOf("7", "8", "9"),
    listOf("*", "0", "#"),
)

/**
 * The in-call keypad (DTMF), shown in place of the control grid. The digits
 * sent so far are one line at the top; each press plays the local tone and a
 * tap of haptics, then passes the digit on through [onDigit].
 */
@Composable
internal fun InCallKeypad(
    sent: String,
    onDigit: (String) -> Unit,
    modifier: Modifier = Modifier,
    playTone: Boolean = true,
    keySize: Dp = Sizes.dialKey,
) {
    val haptic = LocalHapticFeedback.current
    val tone = remember {
        try {
            ToneGenerator(AudioManager.STREAM_DTMF, 80)
        } catch (_: RuntimeException) {
            null
        }
    }
    DisposableEffect(tone) { onDispose { tone?.release() } }
    val compact = keySize <= Sizes.iconButton
    val sentDescription = stringResource(R.string.ui_call_keypad_sent)
    // The system "dial pad tones" setting, and no tone on speaker, where the mic would hear it.
    val context = LocalContext.current
    val tonesOn = remember {
        Settings.System.getInt(context.contentResolver, Settings.System.DTMF_TONE_WHEN_DIALING, 1) == 1
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) Spacing.xxs else Sizes.dialKeyGapV),
    ) {
        // One node for TalkBack ("Digits sent 55", read politely as it grows): the
        // text inside has no semantics of its own, so tests find it by [KeypadTags.SENT].
        Box(
            Modifier
                .testTag(KeypadTags.SENT)
                .fillMaxWidth()
                .heightIn(min = if (compact) Spacing.xxl else Sizes.primaryButton)
                .clearAndSetSemantics {
                    contentDescription = "$sentDescription $sent"
                    liveRegion = LiveRegionMode.Polite
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                sent,
                style = (if (compact) MaterialTheme.typography.titleLarge else AriaType.display).copy(textAlign = TextAlign.Center),
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        KeypadRows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Sizes.dialKeyGapH)) {
                row.forEach { digit ->
                    DialKey(
                        digit = digit,
                        size = keySize,
                        onClick = {
                            if (tonesOn && playTone) tone?.startTone(DtmfTones[digit] ?: ToneGenerator.TONE_DTMF_0, 80)
                            haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                            onDigit(digit)
                        },
                    )
                }
            }
        }
    }
}
