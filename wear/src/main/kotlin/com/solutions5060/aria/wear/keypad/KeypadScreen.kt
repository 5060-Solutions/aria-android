package com.solutions5060.aria.wear.keypad

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.wear.R

private val Rows = listOf("123", "456", "789", "*0#")

/**
 * A 4x3 grid, a delete key and a Call button, laid out by weight so all of it
 * fits a small round screen without scrolling. DTMF is not sent from here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KeypadScreen(
    onCall: (number: String) -> Unit,
    onQuickCall: ((number: String) -> Unit)?,
    /** The bottom button's label; Call unless another screen reuses the keypad to pick a number. */
    actionLabel: String = stringResource(R.string.wear_call),
) {
    var typed by rememberSaveable { mutableStateOf("") }
    // A full-screen dialer: the clock would sit on the typed number, so it is left out here.
    ScreenScaffold(timeText = {}) {
        Column(
            Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 12.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Inset further than the grid: this row is nearest the round edge.
            Row(Modifier.fillMaxWidth().weight(0.7f).padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = typed,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                )
                if (typed.isNotEmpty()) {
                    Key(
                        label = null,
                        icon = R.drawable.ic_keypad_delete,
                        description = stringResource(R.string.wear_keypad_delete),
                        modifier = Modifier.fillMaxHeight().weight(0.6f),
                        onClick = { typed = Keypad.backspace(typed) },
                        onLongClick = { typed = "" },
                    )
                }
            }
            for (row in Rows) {
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (key in row) {
                        Key(
                            label = key.toString(),
                            modifier = Modifier.fillMaxHeight().weight(1f),
                            onClick = { typed = Keypad.append(typed, key) },
                            onLongClick = if (key == '0') {
                                // A plus only starts a number; further on the long-press is just a 0.
                                { typed = Keypad.append(typed, if (typed.isEmpty()) '+' else '0') }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
            val enabled = typed.isNotEmpty()
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer)
                    .combinedClickable(
                        enabled = enabled,
                        role = Role.Button,
                        onLongClickLabel = if (onQuickCall != null) stringResource(R.string.wear_call_quick) else null,
                        onClick = { onCall(typed) },
                        onLongClick = onQuickCall?.let { quick -> { quick(typed) } },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    actionLabel,
                    color = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Key(
    /** The key's text; null for a key drawn as [icon]. */
    label: String?,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    /**
     * Drawn instead of a label, with [description] as its only spoken name: an icon keeps its size and
     * place where a glyph from a fallback font would not.
     */
    @DrawableRes icon: Int? = null,
    description: String? = null,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        icon?.let { Icon(painterResource(it), contentDescription = description, modifier = Modifier.size(18.dp)) }
        label?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = Color.Unspecified) }
    }
}
