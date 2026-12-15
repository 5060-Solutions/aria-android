package com.solutions5060.aria.wear.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PhoneForwarded
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Voicemail
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.ui.Routes
import com.solutions5060.aria.wear.ui.components.AriaEdgeButton
import com.solutions5060.aria.wear.ui.components.AriaListRow
import com.solutions5060.aria.wear.ui.components.AriaScreen
import com.solutions5060.aria.wear.ui.components.BadgedShortcut
import com.solutions5060.aria.wear.ui.components.CountBadge
import com.solutions5060.aria.wear.ui.components.shortcutDescription
import com.solutions5060.aria.wear.ui.fitsOneLine
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp

private val ReadyGreen = Color(0xFF7DDCB0)
private val NotReadyGray = Color(0xFF8A938C)

/**
 * Home: a "Move here" row while the phone has a call, the three counted shortcuts, Forwarding
 * (with its state), Settings, and Keypad as the screen's edge button. Sign out lives in Settings.
 */
@Composable
fun HomeScreen(
    state: HomeState,
    onOpen: (route: String) -> Unit,
    onMoveHere: () -> Unit,
    /** Offer the Company list: the PBX serves a directory. */
    company: Boolean = false,
) {
    LaunchedEffect(state.status) {
        if (state.status == WatchLineStatus.NEEDS_PAIRING || state.status == WatchLineStatus.UNPAIRED) {
            onOpen(Routes.PAIR_FROM_PHONE)
        }
    }

    AriaScreen(
        edgeButton = {
            AriaEdgeButton(
                text = stringResource(R.string.wear_home_keypad),
                icon = Icons.Filled.Dialpad,
                onClick = { onOpen(Routes.KEYPAD) },
            )
        },
    ) {
        item { StatusRow(state.status) }
        val call = state.phoneCall
        if (call?.active == true) {
            item {
                MoveHereRow(
                    caller = call.name?.ifBlank { null } ?: call.remoteNumber.orEmpty(),
                    device = call.deviceLabel,
                    onClick = onMoveHere,
                )
            }
        }
        item {
            Shortcuts(
                listOf(
                    Shortcut(Icons.Filled.History, stringResource(R.string.wear_home_recents), state.glance.missedCalls, Routes.RECENTS),
                    Shortcut(Icons.Filled.Voicemail, stringResource(R.string.wear_home_voicemail), state.glance.unreadVoicemail, Routes.VOICEMAIL),
                    Shortcut(Icons.Filled.Message, stringResource(R.string.wear_home_messages), state.glance.unreadMessages, Routes.MESSAGES),
                ),
                onOpen = onOpen,
            )
        }
        // The company directory, when the PBX serves one.
        if (company) {
            item {
                AriaListRow(
                    title = stringResource(R.string.wear_home_company),
                    subtitle = null,
                    onClick = { onOpen(Routes.COMPANY) },
                    leading = { RowIcon(Icons.Filled.Groups) },
                )
            }
        }
        item {
            AriaListRow(
                title = stringResource(R.string.wear_home_forwarding),
                subtitle = state.forwarding?.let { stringResource(forwardingText(it)) },
                onClick = { onOpen(Routes.FORWARDING) },
                leading = { RowIcon(Icons.AutoMirrored.Filled.PhoneForwarded) },
            )
        }
        item {
            AriaListRow(
                title = stringResource(R.string.wear_home_settings),
                subtitle = null,
                onClick = { onOpen(Routes.SETTINGS) },
                leading = { RowIcon(Icons.Filled.Settings) },
            )
        }
    }
}

private class Shortcut(val icon: ImageVector, val label: String, val badge: Int, val route: String)

/**
 * The three counted shortcuts: round buttons side by side with their names beneath when every
 * name fits its third of the row (12 sp at the least), else full-width rows with the count at the
 * end, as at the largest system font size or with longer names ("Nachrichten").
 */
@Composable
private fun Shortcuts(shortcuts: List<Shortcut>, onOpen: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val slot = maxWidth / shortcuts.size
        val style = MaterialTheme.typography.bodySmall
        val fits = shortcuts.all { fitsOneLine(it.label, style, slot - SHORTCUT_LABEL_MARGIN) }
        if (fits) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                shortcuts.forEach {
                    BadgedShortcut(it.icon, it.label, it.badge, labelWidth = slot - SHORTCUT_LABEL_MARGIN) { onOpen(it.route) }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                shortcuts.forEach {
                    val description = shortcutDescription(it.label, it.badge)
                    AriaListRow(
                        title = it.label,
                        subtitle = null,
                        onClick = { onOpen(it.route) },
                        leading = { RowIcon(it.icon) },
                        trailing = if (it.badge > 0) ({ CountBadge(it.badge) }) else null,
                        modifier = Modifier.semantics { contentDescription = description },
                    )
                }
            }
        }
    }
}

/** Space kept between two shortcut names. */
private val SHORTCUT_LABEL_MARGIN = 4.dp

private fun forwardingText(summary: ForwardingSummary): Int = when (summary) {
    ForwardingSummary.DND -> R.string.wear_home_forwarding_dnd
    ForwardingSummary.ALWAYS -> R.string.wear_home_forwarding_always
    ForwardingSummary.ON -> R.string.wear_home_forwarding_on
    ForwardingSummary.OFF -> R.string.wear_home_forwarding_off
}

@Composable
private fun RowIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
}

/** The tonal-green "Move here" row: who is on the phone, and which device holds the call. */
@Composable
private fun MoveHereRow(caller: String, device: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = scheme.primaryContainer, contentColor = scheme.onPrimaryContainer),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Icon(Icons.Filled.PhoneAndroid, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.wear_home_move_here),
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (device.isBlank()) caller else stringResource(R.string.wear_home_move_here_from, caller, device),
                fontSize = 12.sp,
                // Four lines: a long name and the device at the largest font size.
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StatusRow(status: WatchLineStatus) {
    val ready = status == WatchLineStatus.READY
    Row(
        modifier = Modifier.padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.size(8.dp).background(if (ready) ReadyGreen else NotReadyGray, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (ready) stringResource(R.string.wear_home_status, stringResource(statusText(status))) else stringResource(statusText(status)),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun statusText(status: WatchLineStatus): Int = when (status) {
    WatchLineStatus.READY -> R.string.wear_status_ready
    WatchLineStatus.NO_NETWORK -> R.string.wear_status_no_network
    WatchLineStatus.NOT_REGISTERED -> R.string.wear_status_not_registered
    WatchLineStatus.NEEDS_PAIRING, WatchLineStatus.UNPAIRED -> R.string.wear_status_needs_pairing
}
