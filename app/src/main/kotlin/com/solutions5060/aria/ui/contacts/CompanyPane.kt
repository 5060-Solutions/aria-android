package com.solutions5060.aria.ui.contacts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.solutions5060.aria.R
import com.solutions5060.aria.directory.DirectoryEntry
import com.solutions5060.aria.directory.DirectoryKind
import com.solutions5060.aria.directory.DirectoryRepository
import com.solutions5060.aria.ui.call.CallSheet
import com.solutions5060.aria.ui.components.AriaIcon
import com.solutions5060.aria.ui.components.AriaListItem
import com.solutions5060.aria.ui.components.Avatar
import com.solutions5060.aria.ui.components.EmptyState
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.ui.components.SearchField
import com.solutions5060.aria.ui.components.rememberDirectoryPhoto
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.Sizes
import com.solutions5060.aria.ui.theme.Spacing

/**
 * The Company tab: the directory searched by name, extension, title, department or number, people then
 * groups. A row's call button dials the extension; its message button (people with a company number,
 * when [onMessage] is given) opens a text conversation. Tapping a row shows the details.
 */
@Composable
fun CompanyPane(
    state: CompanyUiState,
    onSearch: (String) -> Unit,
    onCall: (String) -> Unit,
    onMessage: ((String) -> Unit)?,
) {
    var open by remember { mutableStateOf<DirectoryEntry?>(null) }
    open?.let { entry ->
        CompanySheet(
            entry = entry,
            onCall = { open = null; onCall(it) },
            onMessage = onMessage?.let { send -> { number: String -> open = null; send(number) } },
            onDismiss = { open = null },
        )
    }
    val results = state.results
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.rowGap),
    ) {
        item(key = "search") {
            SearchField(
                query = state.query,
                onQueryChange = onSearch,
                placeholder = stringResource(R.string.company_search),
                modifier = Modifier
                    .padding(horizontal = Spacing.screen)
                    .padding(bottom = Spacing.sm),
            )
        }
        if (results.isEmpty) {
            item(key = "empty") {
                Box(Modifier.fillMaxWidth().padding(top = Spacing.xl), contentAlignment = Alignment.Center) {
                    if (state.query.isBlank()) {
                        EmptyState(
                            icon = AriaIcons.Contacts,
                            title = stringResource(R.string.company_empty),
                            body = stringResource(R.string.company_empty_body),
                        )
                    } else {
                        EmptyState(
                            icon = AriaIcons.Search,
                            title = stringResource(R.string.ui_contacts_no_match),
                            body = stringResource(R.string.ui_contacts_no_match_body),
                        )
                    }
                }
            }
        }
        section("people", R.string.company_people, results.people, onCall, onMessage) { open = it }
        section("groups", R.string.company_groups, results.groups, onCall, onMessage) { open = it }
    }
}

private fun LazyListScope.section(
    key: String,
    title: Int,
    entries: List<DirectoryEntry>,
    onCall: (String) -> Unit,
    onMessage: ((String) -> Unit)?,
    onOpen: (DirectoryEntry) -> Unit,
) {
    if (entries.isEmpty()) return
    item(key = "h-$key") {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(start = Spacing.screen + Spacing.xxs, top = Spacing.md, bottom = Spacing.xs)
                .semantics { heading() },
        )
    }
    items(entries, key = { "c-" + it.extensionId }) { entry ->
        CompanyRow(entry, onCall, onMessage, onOpen, Modifier.padding(horizontal = Spacing.screen))
    }
}

@Composable
private fun CompanyRow(
    entry: DirectoryEntry,
    onCall: (String) -> Unit,
    onMessage: ((String) -> Unit)?,
    onOpen: (DirectoryEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val texting = entry.numbers.firstOrNull()?.takeIf { onMessage != null && !entry.kind.isGroup }
    AriaListItem(
        headline = entry.displayName,
        supporting = supportingLine(entry),
        leading = {
            Avatar(entry.displayName, key = entry.extensionId, photo = rememberDirectoryPhoto(entry, DirectoryRepository.SMALL))
        },
        trailing = {
            if (texting != null && onMessage != null) {
                IconButton(onClick = { onMessage(texting) }) {
                    AriaIcon(AriaIcons.Messages, stringResource(R.string.company_message_name, entry.displayName))
                }
            }
            IconButton(onClick = { onCall(entry.number) }) {
                AriaIcon(
                    AriaIcons.Call,
                    stringResource(R.string.ui_history_call_name, entry.displayName),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        onClick = { onOpen(entry) },
        onClickLabel = stringResource(R.string.company_show_details),
        modifier = modifier,
    )
}

/** "Ext. 1001 · Sales Director · Sales", or "Ext. 6000 · Queue" for a group. */
@Composable
private fun supportingLine(entry: DirectoryEntry): String = listOfNotNull(
    stringResource(R.string.company_extension, entry.number),
    kindLabel(entry.kind),
    entry.role,
).joinToString(" · ")

@Composable
private fun kindLabel(kind: DirectoryKind): String? = when (kind) {
    DirectoryKind.PERSON -> null
    DirectoryKind.RING_GROUP -> stringResource(R.string.company_kind_ring_group)
    DirectoryKind.QUEUE -> stringResource(R.string.company_kind_queue)
    DirectoryKind.CONFERENCE -> stringResource(R.string.company_kind_conference)
}

/** The entry's photo, title and department, its extension and each company number, each callable. */
@Composable
private fun CompanySheet(
    entry: DirectoryEntry,
    onCall: (String) -> Unit,
    onMessage: ((String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    CallSheet(title = entry.displayName, onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Avatar(
                entry.displayName,
                key = entry.extensionId,
                size = Sizes.avatarLarge,
                photo = rememberDirectoryPhoto(entry, DirectoryRepository.MEDIUM),
            )
        }
        listOfNotNull(kindLabel(entry.kind), entry.role).joinToString(" · ").ifEmpty { null }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.xs),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.rowGap)) {
            AriaListItem(
                headline = stringResource(R.string.company_extension, entry.number),
                trailing = {
                    FilledTonalIconButton(onClick = { onCall(entry.number) }) {
                        AriaIcon(AriaIcons.Call, stringResource(R.string.ui_history_call_name, entry.number))
                    }
                },
                onClick = { onCall(entry.number) },
                onClickLabel = stringResource(R.string.ui_dialer_call),
            )
            entry.numbers.forEach { number ->
                AriaListItem(
                    headline = PhoneFormat.display(number),
                    supporting = stringResource(R.string.company_direct_number),
                    trailing = {
                        if (onMessage != null && !entry.kind.isGroup) {
                            IconButton(onClick = { onMessage(number) }) {
                                AriaIcon(AriaIcons.Messages, stringResource(R.string.company_message_name, entry.displayName))
                            }
                        }
                        FilledTonalIconButton(onClick = { onCall(number) }) {
                            AriaIcon(AriaIcons.Call, stringResource(R.string.ui_history_call_name, number))
                        }
                    },
                    onClick = { onCall(number) },
                    onClickLabel = stringResource(R.string.ui_dialer_call),
                )
            }
        }
    }
}
