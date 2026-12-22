package com.solutions5060.aria.ui.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import com.solutions5060.aria.ui.components.Avatar
import com.solutions5060.aria.ui.components.SectionCard
import com.solutions5060.aria.ui.theme.Sizes
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.solutions5060.aria.service.TransferStatus
import com.solutions5060.aria.ui.components.AriaSwitchRow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.solutions5060.aria.R
import com.solutions5060.aria.provisioning.DeepLink
import com.solutions5060.aria.provisioning.DeepLinks
import com.solutions5060.aria.provisioning.ProvisioningCredentials
import com.solutions5060.aria.service.AddLineResult
import com.solutions5060.aria.service.CallingAccount
import com.solutions5060.aria.service.CallingAccounts
import com.solutions5060.aria.service.LineStatus
import com.solutions5060.aria.service.PhoneLines
import com.solutions5060.aria.ui.call.CallSheet
import com.solutions5060.aria.ui.components.AriaButton
import com.solutions5060.aria.ui.components.AriaButtonStyle
import com.solutions5060.aria.ui.components.AriaIcon
import com.solutions5060.aria.ui.components.AriaListItem
import com.solutions5060.aria.ui.components.CallingLinePicker
import com.solutions5060.aria.ui.components.RegistrationStatus
import com.solutions5060.aria.ui.components.RowIcon
import com.solutions5060.aria.ui.components.RowShape
import com.solutions5060.aria.ui.components.StatusDot
import com.solutions5060.aria.ui.components.registration
import com.solutions5060.aria.ui.setup.ManualSetupScreen
import com.solutions5060.aria.ui.setup.SetupLinkEntrySheet
import com.solutions5060.aria.ui.setup.SetupMethod
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.Spacing

@Composable
internal fun CallingAccountsSection(
    accounts: CallingAccounts,
    primaryStatus: RegistrationStatus,
    onAdd: () -> Unit,
) {
    var chooseLine by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<CallingAccount?>(null) }
    var inUse by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.rowGap)) {
        if (accounts.multiple) {
            accounts.lines.filterNot { it.primary }.forEach { line ->
                val status = line.registration(primaryStatus)
                SectionCard {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(line.title, key = line.id, size = Sizes.avatar)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                            Text(line.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(R.string.ui_settings_ext_domain, line.number, line.domain),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                            ) {
                                StatusDot(status)
                                Text(
                                    stringResource(status.label), style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (line.status == LineStatus.OFFLINE) {
                                TextButton(onClick = { PhoneLines.retry(line.id) }) {
                                    Text(stringResource(R.string.ui_connection_reconnect))
                                }
                            }
                        }
                        IconButton(onClick = { removing = line }, modifier = Modifier.testTag("remove_line_" + line.id)) {
                            AriaIcon(AriaIcons.Delete, stringResource(R.string.line_remove) + " " + line.address)
                        }
                    }
                }
            }
            AriaListItem(
                headline = stringResource(R.string.line_outgoing),
                supporting = accounts.outgoing?.address,
                leading = { RowIcon(AriaIcons.Dialer) },
                trailing = { AriaIcon(AriaIcons.ExpandMore, null) },
                onClick = { chooseLine = true },
                shape = RowShape.Pill,
                modifier = Modifier.testTag("outgoing_line_settings"),
            )
        }
        AriaButton(
            text = stringResource(R.string.line_add),
            onClick = onAdd,
            style = AriaButtonStyle.Prominent,
            icon = AriaIcons.PersonAdd,
            modifier = Modifier.fillMaxWidth().testTag("add_calling_account"),
        )
    }
    if (chooseLine) {
        CallingLinePicker(
            accounts, primaryStatus, onSelect = { PhoneLines.select(it); chooseLine = false },
            onDismiss = { chooseLine = false },
        )
    }
    removing?.let { line ->
        fun cancel() { removing = null; inUse = false }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text(stringResource(R.string.line_remove)) },
            text = {
                Text(if (inUse) stringResource(R.string.line_in_use) else stringResource(R.string.line_remove_body, line.address))
            },
            confirmButton = {
                if (!inUse) TextButton(onClick = {
                    if (PhoneLines.remove(line.id)) cancel() else inUse = true
                }) { Text(stringResource(R.string.line_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = ::cancel) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** Passwords and setup links are never written to a saved-state bundle. */
@Composable
internal fun AddCallingAccount(onDismiss: () -> Unit) {
    var method by remember { mutableStateOf<SetupMethod?>(null) }
    var pending by remember { mutableStateOf<ProvisioningCredentials?>(null) }
    fun openLink(link: String) {
        onDismiss()
        DeepLinks.offer(DeepLink.Provision(link))
    }
    pending?.let {
        AddAccountProgress(it, onDismiss)
        return
    }
    when (method) {
        null -> CallSheet(title = stringResource(R.string.line_add), onDismiss = onDismiss) {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(stringResource(R.string.line_secondary), style = MaterialTheme.typography.bodyMedium)
                AriaButton(
                    stringResource(R.string.ui_settings_scan_qr), { method = SetupMethod.Qr },
                    Modifier.fillMaxWidth(), icon = AriaIcons.QrScan,
                )
                AriaButton(
                    stringResource(R.string.ui_onboarding_open_link), { method = SetupMethod.Link },
                    Modifier.fillMaxWidth(), style = AriaButtonStyle.Standard, icon = AriaIcons.Link,
                )
                AriaButton(
                    stringResource(R.string.ui_onboarding_manual), { method = SetupMethod.Manual },
                    Modifier.fillMaxWidth(), style = AriaButtonStyle.Standard, icon = AriaIcons.Edit,
                )
            }
        }
        SetupMethod.Link -> SetupLinkEntrySheet(onOpen = ::openLink, onDismiss = { method = null })
        else -> Dialog(
            onDismissRequest = { method = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(Modifier.fillMaxSize()) {
                BackHandler { method = null }
                if (method == SetupMethod.Qr) {
                    QRScannerScreen(
                        onCredentialsScanned = { pending = it },
                        onSetupLinkScanned = ::openLink,
                        onDismiss = { method = null },
                    )
                } else {
                    ManualSetupScreen(
                        onBack = { method = null },
                        onSignedIn = { pending = it },
                        // AddAccountProgress signs in and registers without touching primary preferences.
                        verify = {},
                    )
                }
            }
        }
    }
}

@StringRes
private fun AddLineResult.message(): Int = when (this) {
    AddLineResult.ADDED -> error("A successful addition has no error message")
    AddLineResult.ALREADY_ADDED -> R.string.line_duplicate
    AddLineResult.SIGN_IN_REQUIRED -> R.string.line_offline_primary
    AddLineResult.PUSH_REQUIRED -> R.string.line_wait_push
    AddLineResult.UNSUPPORTED -> R.string.line_unsupported
    AddLineResult.FAILED -> R.string.line_failed
}

@Composable
internal fun AddAccountProgress(config: ProvisioningCredentials, onDone: () -> Unit) {
    var problem by remember { mutableStateOf<AddLineResult?>(null) }
    LaunchedEffect(config) {
        val result = PhoneLines.add(config)
        if (result == AddLineResult.ADDED) onDone() else problem = result
    }
    AlertDialog(
        onDismissRequest = { if (problem != null) onDone() },
        title = { Text(stringResource(if (problem == null) R.string.line_connecting else R.string.line_add)) },
        text = {
            val failure = problem
            if (failure == null) CircularProgressIndicator() else Text(stringResource(failure.message()))
        },
        confirmButton = {
            if (problem != null) TextButton(onClick = onDone) { Text(stringResource(android.R.string.ok)) }
        },
    )
}

@Composable
internal fun TransferSetting(status: TransferStatus, onChange: (Boolean) -> Unit) {
    val detail = when (status) {
        TransferStatus.OFF -> R.string.transfer_off
        TransferStatus.REMOVING -> R.string.transfer_removing
        TransferStatus.WAITING -> R.string.transfer_waiting
        TransferStatus.CLOUD -> R.string.transfer_cloud
        TransferStatus.NEARBY -> R.string.transfer_nearby
        TransferStatus.PARTIAL -> R.string.transfer_partial
        TransferStatus.UNAVAILABLE -> R.string.transfer_unavailable
    }
    AriaSwitchRow(
        headline = stringResource(R.string.transfer_title),
        supporting = stringResource(detail),
        checked = status != TransferStatus.OFF && status != TransferStatus.REMOVING,
        onCheckedChange = onChange,
        leading = { RowIcon(AriaIcons.Sync) },
        modifier = Modifier.testTag("automatic_account_transfer"),
    )
}
