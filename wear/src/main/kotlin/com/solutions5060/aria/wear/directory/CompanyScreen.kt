package com.solutions5060.aria.wear.directory

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.directory.CompanySearchWatch
import com.solutions5060.aria.directory.DirectoryEntry
import com.solutions5060.aria.wear.R

/** The company's people, then its groups; a tap opens the number screen, where the call is placed. */
@Composable
fun CompanyScreen(onOpenNumber: (number: String, name: String?) -> Unit) {
    val context = LocalContext.current
    val state by WatchDirectory.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { WatchDirectory.refresh(context) }
    val (people, groups) = remember(state) { CompanySearchWatch.split(state.people) }
    if (people.isEmpty() && groups.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.wear_company_empty), textAlign = TextAlign.Center)
        }
        return
    }
    val listState = rememberScalingLazyListState()
    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
            item { ListHeader { Text(stringResource(R.string.wear_home_company)) } }
            items(people, key = { it.extensionId }) { CompanyRow(it, onOpenNumber) }
            if (groups.isNotEmpty()) {
                item { ListHeader { Text(stringResource(R.string.wear_company_groups)) } }
                items(groups, key = { it.extensionId }) { CompanyRow(it, onOpenNumber) }
            }
        }
    }
}

@Composable
private fun CompanyRow(entry: DirectoryEntry, onOpenNumber: (String, String?) -> Unit) {
    Button(
        onClick = { onOpenNumber(entry.number, entry.displayName) },
        modifier = Modifier.fillMaxWidth(),
        icon = if (entry.photo != null) {
            { DirectoryAvatar(entry, size = 24.dp) }
        } else {
            null
        },
        label = { Text(entry.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = {
            Text(
                listOfNotNull(stringResource(R.string.wear_company_extension, entry.number), entry.title).joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}
