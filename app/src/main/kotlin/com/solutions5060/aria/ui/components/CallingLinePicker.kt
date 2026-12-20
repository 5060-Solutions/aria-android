package com.solutions5060.aria.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.solutions5060.aria.R
import com.solutions5060.aria.service.CallingAccount
import com.solutions5060.aria.service.CallingAccounts
import com.solutions5060.aria.service.LineStatus
import com.solutions5060.aria.ui.call.CallSheet
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.Spacing

internal fun CallingAccount.registration(primaryStatus: RegistrationStatus): RegistrationStatus {
    if (primary) return primaryStatus
    return when (status) {
        LineStatus.CONNECTED -> RegistrationStatus.Registered
        LineStatus.CONNECTING -> RegistrationStatus.Connecting
        LineStatus.OFFLINE -> RegistrationStatus.Offline
    }
}

/** Avoid ambiguous 'From 1001' if both companies use the same extension. */
internal fun CallingAccounts.shortLabel(line: CallingAccount): String =
    if (lines.count { it.number == line.number } > 1) line.address else line.number

@Composable
internal fun CallingLinePicker(
    accounts: CallingAccounts,
    primaryStatus: RegistrationStatus,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
    onConnection: (() -> Unit)? = null,
) {
    if (!accounts.multiple) return
    CallSheet(title = stringResource(R.string.line_outgoing), onDismiss = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                stringResource(R.string.line_explainer),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (line in accounts.lines) {
                val chosen = accounts.outboundId == line.route
                val status = line.registration(primaryStatus)
                AriaListItem(
                    headline = line.title,
                    supporting = line.address + " · " + stringResource(status.label),
                    leading = { StatusDot(status) },
                    trailing = { RadioButton(selected = chosen, onClick = null) },
                    onClick = { onSelect(line.route) },
                    shape = RowShape.Pill,
                    containerColor = if (chosen) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.semantics { selected = chosen }.testTag("outgoing_line_" + line.id),
                )
            }
            if (onConnection != null) {
                AriaButton(
                    text = stringResource(R.string.line_primary_connection),
                    onClick = onConnection,
                    style = AriaButtonStyle.Plain,
                    icon = AriaIcons.Info,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
