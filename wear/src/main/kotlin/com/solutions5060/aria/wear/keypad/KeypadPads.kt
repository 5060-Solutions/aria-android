package com.solutions5060.aria.wear.keypad

import com.solutions5060.aria.wear.ui.fitsOneLine
import androidx.wear.compose.material3.LocalTextStyle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.theme.AriaWearColors

/** Shrinks the typed digits as they grow, so a full number stays readable in the middle. */
internal fun digitsSize(length: Int): TextUnit = when {
    length <= 8 -> 18.sp
    length <= 11 -> 15.sp
    else -> 13.sp
}

/**
 * The dial pad: the ring, with the number, backspace and a round Call button in the middle.
 * Long-press 0 for a plus at the start of a number; long-press Call to use the remembered
 * device (when [onQuickCall] is given).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DialPad(
    number: String,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onCall: () -> Unit,
    onQuickCall: (() -> Unit)?,
    /** The middle button's spoken name and icon: Call, unless the pad picks a number for another screen. */
    actionLabel: String = stringResource(R.string.wear_call),
    actionIcon: ImageVector = Icons.Filled.Call,
) {
    val scheme = MaterialTheme.colorScheme
    RingKeypad(
        onKey = onKey,
        onLongKey = { k -> onKey(if (k == '0' && number.isEmpty()) '+' else k) },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = number,
                    fontSize = digitsSize(number.length),
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                    modifier = Modifier.widthIn(max = 64.dp),
                )
                if (number.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .combinedClickable(
                                role = Role.Button,
                                onClickLabel = stringResource(R.string.wear_keypad_delete),
                                onClick = onBackspace,
                                onLongClick = onClear,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Backspace,
                            contentDescription = stringResource(R.string.wear_keypad_delete),
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            val enabled = number.isNotEmpty()
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (enabled) scheme.primary else scheme.surfaceContainerHigh)
                    .combinedClickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClickLabel = actionLabel,
                        onLongClickLabel = if (onQuickCall != null) stringResource(R.string.wear_call_quick) else null,
                        onClick = onCall,
                        onLongClick = onQuickCall,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    actionIcon,
                    contentDescription = actionLabel,
                    tint = if (enabled) scheme.onPrimary else scheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/** The widest the call keypad's top line can be inside the ring on a 41 mm round. */
private val HINT_WIDTH = 80.dp

/**
 * The call keypad (DTMF): the ring, with "Keypad · <timer>", the digits sent, Close and End in
 * the middle. Each tone goes out on lift.
 */
@Composable
fun DtmfPad(
    sent: String,
    timerText: String,
    onKey: (Char) -> Unit,
    onClose: () -> Unit,
    onEnd: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    RingKeypad(onKey = onKey) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            // "Keypad · 1:27", or the timer alone where that does not fit the ring's middle (the
            // largest font size on a 41 mm round).
            val full = stringResource(R.string.wear_keypad_timer, timerText)
            val style = LocalTextStyle.current.merge(fontSize = 12.sp)
            Text(
                text = if (fitsOneLine(full, style, HINT_WIDTH)) full else timerText,
                style = style,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.widthIn(max = HINT_WIDTH),
            )
            Text(
                text = sent,
                fontSize = digitsSize(sent.length),
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
                modifier = Modifier.widthIn(max = 72.dp),
            )
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CenterRoundButton(
                    label = stringResource(R.string.wear_keypad_close),
                    onClick = onClose,
                    container = scheme.surfaceContainerHigh,
                ) { Icon(Icons.Filled.Close, contentDescription = null, tint = scheme.onSurface, modifier = Modifier.size(20.dp)) }
                CenterRoundButton(
                    label = stringResource(R.string.wear_end),
                    onClick = onEnd,
                    container = AriaWearColors.CallRed,
                ) { Icon(Icons.Filled.CallEnd, contentDescription = null, tint = AriaWearColors.OnCallRed, modifier = Modifier.size(20.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CenterRoundButton(
    label: String,
    onClick: () -> Unit,
    container: Color,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(container)
            .combinedClickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}
