package com.solutions5060.aria.wear.recents

import com.solutions5060.aria.wear.directory.WatchDirectory
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.MaterialTheme
import com.solutions5060.aria.messaging.MessagingJson
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.components.AriaListRow
import com.solutions5060.aria.wear.ui.components.AriaScreen
import com.solutions5060.aria.wear.ui.components.ListAvatar
import com.solutions5060.aria.wear.ui.components.StateNote
import com.solutions5060.aria.wear.ui.theme.AriaWearColors
import androidx.wear.compose.material3.Icon

@Composable
fun RecentsScreen(onOpenNumber: (number: String, name: String?) -> Unit) {
    val model: RecentsViewModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refresh() }
    RecentsContent(state, onOpenNumber, onRetry = { model.refresh() })
}

/** The recent calls as drawn from [state]; stateless so the debug gallery can show it. */
@Composable
fun RecentsContent(
    state: RecentsState,
    onOpenNumber: (number: String, name: String?) -> Unit,
    onRetry: () -> Unit,
) {
    val title = stringResource(R.string.wear_home_recents)
    when (val s = state) {
        RecentsState.Loading -> Box(Modifier)
        is RecentsState.Failed -> AriaScreen(title = title) {
            item { StateNote(stringResource(R.string.wear_error_load), onTap = onRetry) }
        }
        is RecentsState.Loaded -> AriaScreen(title = title) {
            if (s.calls.isEmpty()) {
                item { StateNote(stringResource(R.string.wear_recents_empty)) }
            } else {
                items(s.calls, key = { it.id }) { call -> RecentRow(call, onOpenNumber) }
            }
        }
    }
}

@Composable
private fun RecentRow(call: RecentCall, onOpenNumber: (String, String?) -> Unit) {
    val dialable = call.dialable
    val context = LocalContext.current
    val directory by WatchDirectory.state.collectAsStateWithLifecycle()
    // A colleague by the company directory's name and photo.
    val company = remember(dialable, directory) { dialable?.let { WatchDirectory.match(context, it) } }
    val name = company?.displayName ?: call.name
    val label = when {
        !name.isNullOrEmpty() -> name
        dialable == null -> stringResource(R.string.wear_unknown_caller)
        else -> PhoneFormat.display(call.number)
    }
    val kind = stringResource(Recents.kindLabel(call))
    val icon = when {
        call.missed -> Icons.AutoMirrored.Filled.CallMissed
        call.direction == RecentDirection.IN -> Icons.AutoMirrored.Filled.CallReceived
        else -> Icons.AutoMirrored.Filled.CallMade
    }
    val time = MessagingJson.displayTime(call.startedAt)
    // Keep the date or time together. Avoid leaving the separator on a line by itself.
    val largeType = with(LocalConfiguration.current) { screenWidthDp < 200 * fontScale }
    val subtitle = if (largeType) "$kind\n$time" else "$kind · $time"
    AriaListRow(
        title = label,
        subtitle = subtitle,
        onClick = { if (dialable != null) onOpenNumber(dialable, name) },
        leading = { ListAvatar(name = name, number = call.number, colleague = company) },
        // The direction is already spelled out in the subtitle. Give that space to the name.
        trailing = if (largeType) null else ({
            Icon(
                icon,
                contentDescription = null,
                tint = if (call.missed) AriaWearColors.MissedText else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }),
        titleColor = if (call.missed) AriaWearColors.MissedText else MaterialTheme.colorScheme.onSurface,
    )
}
