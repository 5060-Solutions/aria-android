package com.solutions5060.aria.ui.move

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.R
import com.solutions5060.aria.move.ActiveCall
import com.solutions5060.aria.move.CallMoveCoordinator
import com.solutions5060.aria.ui.components.AriaIcon
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.Spacing

object CallMoveTags {
    const val BANNER = "move_banner"
    const val MOVE_HERE = "move_here"

    /** "Moving call here…" with a spinner, in place of the button, while "Move here" runs. */
    const val MOVING_HERE = "move_moving_here"
}

/**
 * "Call with X on <device> · Move here" for each call on another device.
 * Capped in width so a rail-and-list window does not stretch it.
 */
@Composable
fun CallMoveBanner(modifier: Modifier = Modifier) {
    val calls by CallMoveCoordinator.banner.collectAsState()
    val suggested by CallMoveCoordinator.suggested.collectAsState()
    val movingHere by CallMoveCoordinator.movingHere.collectAsState()
    if (calls.isEmpty()) return
    Column(
        // The status bar inset is applied by the shared banner column in AriaApp.
        modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.screen, vertical = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        calls.forEach { call ->
            BannerRow(call, suggestion = suggested?.id == call.id, movingHere = movingHere)
        }
    }
}

@Composable
private fun BannerRow(call: ActiveCall, suggestion: Boolean, movingHere: String?) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag(CallMoveTags.BANNER),
    ) {
        Row(
            Modifier.padding(start = Spacing.md, top = Spacing.xs, bottom = Spacing.xs, end = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                if (suggestion) {
                    Text(
                        stringResource(R.string.move_continue_here),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                Text(
                    stringResource(R.string.move_banner, call.displayName, call.deviceLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (movingHere == call.id) {
                MovingHereStatus()
            } else {
                // One move at a time: another call's "Move here" waits for this one.
                TextButton(
                    onClick = { CallMoveCoordinator.moveHere(call) },
                    enabled = movingHere == null,
                    modifier = Modifier.testTag(CallMoveTags.MOVE_HERE),
                ) { Text(stringResource(R.string.move_here)) }
            }
            IconButton(onClick = { CallMoveCoordinator.dismiss(call.id) }, enabled = movingHere != call.id) {
                AriaIcon(AriaIcons.Close, stringResource(R.string.move_dismiss))
            }
        }
    }
}

@Composable
private fun MovingHereStatus() {
    Row(
        Modifier
            .padding(horizontal = Spacing.sm)
            .testTag(CallMoveTags.MOVING_HERE)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.move_moving_here), style = MaterialTheme.typography.labelLarge)
    }
}
