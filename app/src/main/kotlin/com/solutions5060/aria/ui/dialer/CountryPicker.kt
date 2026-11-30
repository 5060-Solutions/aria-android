package com.solutions5060.aria.ui.dialer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.R
import com.solutions5060.aria.ui.components.CountryFlags

/** The dialer's country picker: every country with its flag and calling code, searchable, [selected] marked. */
@Composable
fun CountryPicker(
    selected: String,
    onPick: (String) -> Unit,
    onReset: () -> Unit,
    hasPick: Boolean,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val all = remember { CountryFlags.all() }
    val shown = remember(query) { all.filter { CountryFlags.matches(it, query) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_dialer_country_title)) },
        text = {
            androidx.compose.foundation.layout.Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.ui_dialer_country_search)) },
                    prefix = { Text(CountryFlags.flag(selected) + " ") },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hasPick) {
                    TextButton(onClick = onReset) { Text(stringResource(R.string.ui_dialer_country_default)) }
                }
                LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                    items(shown, key = { it }) { region ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable(role = Role.Button) { onPick(region) }
                                .semantics(mergeDescendants = true) {},
                        ) {
                            Text(
                                CountryFlags.flag(region),
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.clearAndSetSemantics { },
                            )
                            Text(
                                CountryFlags.name(region),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (region == selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "+" + CountryFlags.callingCode(region).orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_dialer_country_close)) }
        },
    )
}
