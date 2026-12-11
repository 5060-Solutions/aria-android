package com.solutions5060.aria.wear.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.ui.FitText
import com.solutions5060.aria.wear.ui.Routes

private val ReadyGreen = Color(0xFF7DDCB0)
private val NotReadyGray = Color(0xFF8A938C)

/**
 * The five main actions fit on a 192 dp round screen without scrolling: two
 * rows of two tiles and a full-width Forwarding chip. Sign out sits below them.
 */
@Composable
fun HomeScreen(
    state: HomeState,
    onOpen: (route: String) -> Unit,
    onSignOut: (() -> Unit)? = null,
    /** Offer the Company list: the PBX serves a directory. */
    company: Boolean = false,
) {
    val listState = rememberScalingLazyListState()
    var confirmSignOut by remember { mutableStateOf(false) }

    LaunchedEffect(state.status) {
        if (state.status == WatchLineStatus.NEEDS_PAIRING || state.status == WatchLineStatus.UNPAIRED) {
            onOpen(Routes.PAIR_FROM_PHONE)
        }
    }

    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            // Start at the top, not centered on the first item, so all five actions are visible at rest;
            // the top padding keeps the status line clear of the clock.
            autoCentering = null,
            contentPadding = PaddingValues(top = 26.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { StatusRow(state.status) }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    HomeTile(stringResource(R.string.wear_home_recents), state.glance.missedCalls, Modifier.weight(1f)) {
                        onOpen(Routes.RECENTS)
                    }
                    HomeTile(stringResource(R.string.wear_home_keypad), 0, Modifier.weight(1f)) { onOpen(Routes.KEYPAD) }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    HomeTile(stringResource(R.string.wear_home_voicemail), state.glance.unreadVoicemail, Modifier.weight(1f)) {
                        onOpen(Routes.VOICEMAIL)
                    }
                    HomeTile(stringResource(R.string.wear_home_messages), state.glance.unreadMessages, Modifier.weight(1f)) {
                        onOpen(Routes.MESSAGES)
                    }
                }
            }
            // The company directory, when the PBX serves one.
            if (company) {
                item {
                    HomeTile(stringResource(R.string.wear_home_company), 0, Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                        onOpen(Routes.COMPANY)
                    }
                }
            }
            item {
                HomeTile(stringResource(R.string.wear_home_forwarding), 0, Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    onOpen(Routes.FORWARDING)
                }
            }
            if (onSignOut != null) {
                item {
                    FilledTonalButton(onClick = { confirmSignOut = true }, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                        Text(stringResource(R.string.wear_sign_out), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    if (onSignOut != null) {
        AlertDialog(
            visible = confirmSignOut,
            onDismissRequest = { confirmSignOut = false },
            confirmButton = {
                Button(onClick = {
                    confirmSignOut = false
                    onSignOut()
                }) { Text(stringResource(R.string.wear_sign_out)) }
            },
            dismissButton = {
                FilledTonalButton(onClick = { confirmSignOut = false }) { Text(stringResource(R.string.wear_cancel)) }
            },
            title = { Text(stringResource(R.string.wear_sign_out_confirm), textAlign = TextAlign.Center) },
        )
    }
}

@Composable
private fun StatusRow(status: WatchLineStatus) {
    val ready = status == WatchLineStatus.READY
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Spacer(
            Modifier.size(8.dp).background(if (ready) ReadyGreen else NotReadyGray, CircleShape),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (ready) stringResource(R.string.wear_app_name) else stringResource(statusText(status)),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun statusText(status: WatchLineStatus): Int = when (status) {
    WatchLineStatus.READY -> R.string.wear_status_ready
    WatchLineStatus.NO_NETWORK -> R.string.wear_status_no_network
    WatchLineStatus.NOT_REGISTERED -> R.string.wear_status_not_registered
    WatchLineStatus.NEEDS_PAIRING, WatchLineStatus.UNPAIRED -> R.string.wear_status_needs_pairing
}

@Composable
private fun HomeTile(label: String, badge: Int, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.height(40.dp),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            // Below the usual 12 sp floor: at the largest font size "Voicemail" and "Messages" only fit a
            // half-width tile at 10 sp, and a whole word beats an ellipsis on the main actions.
            FitText(label, style = MaterialTheme.typography.labelSmall, minSize = 10.sp)
            if (badge > 0) {
                FitText(badge.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
