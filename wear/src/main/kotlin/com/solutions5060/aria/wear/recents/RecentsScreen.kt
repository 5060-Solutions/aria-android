package com.solutions5060.aria.wear.recents

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.directory.DirectoryAvatar
import com.solutions5060.aria.wear.directory.WatchDirectory

@Composable
fun RecentsScreen(onOpenNumber: (number: String, name: String?) -> Unit) {
    val model: RecentsViewModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refresh() }

    when (val s = state) {
        RecentsState.Loading -> Box(Modifier.fillMaxSize())
        is RecentsState.Failed -> Box(
            Modifier.fillMaxSize().clickable { model.refresh() }.padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.wear_error_load), textAlign = TextAlign.Center)
        }
        is RecentsState.Loaded -> if (s.calls.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.wear_recents_empty), textAlign = TextAlign.Center)
            }
        } else {
            val listState = rememberScalingLazyListState()
            ScreenScaffold(scrollState = listState) {
                ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                    items(s.calls, key = { it.id }) { call -> RecentRow(call, onOpenNumber) }
                }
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
    val company = remember(call.number, directory) { WatchDirectory.match(context, call.number) }
    val name = company?.displayName ?: call.name
    val label = when {
        !name.isNullOrEmpty() -> name
        dialable == null -> stringResource(R.string.wear_unknown_caller)
        else -> PhoneFormat.display(call.number)
    }
    val secondary = when {
        call.missed -> stringResource(R.string.wear_recents_missed)
        call.direction == RecentDirection.IN -> stringResource(R.string.wear_recents_incoming)
        else -> stringResource(R.string.wear_recents_outgoing)
    }
    Button(
        onClick = { if (dialable != null) onOpenNumber(dialable, name) },
        enabled = dialable != null,
        modifier = Modifier.fillMaxWidth(),
        icon = if (company?.photo != null) {
            { DirectoryAvatar(company, size = 24.dp) }
        } else {
            null
        },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = {
            Text(
                secondary,
                maxLines = 1,
                color = if (call.missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}
