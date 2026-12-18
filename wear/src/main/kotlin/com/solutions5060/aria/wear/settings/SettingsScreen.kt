package com.solutions5060.aria.wear.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.home.statusText
import com.solutions5060.aria.wear.status.WatchStatus
import com.solutions5060.aria.wear.ui.components.AriaListRow
import com.solutions5060.aria.wear.ui.components.AriaScreen

/** Settings with what it reads from the watch: the language choice, the line status and the extension. */
@Composable
fun SettingsRoute(onOpenLanguage: () -> Unit, onSignOut: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val status by WatchStatus.current.collectAsStateWithLifecycle()
    // Re-read each time the screen is shown: coming back from Language may have changed the choice.
    val choice = remember { WatchLanguage.choice(context) }
    val phoneTag = remember { WatchLanguage.phoneTag(context) }
    val extension = remember { WatchAccountStore(context).account()?.extension }
    val languageName = languageSubtitle(choice, phoneTag)
    val state = stringResource(statusText(status))
    SettingsScreen(
        languageSummary = languageName,
        lineStatus = state,
        extension = extension,
        onLanguage = onOpenLanguage,
        onSignOut = onSignOut,
    )
}

/** "Same as phone (English)", "Watch language (Deutsch)", or the picked language's own name. */
@Composable
internal fun languageSubtitle(choice: WatchLanguageChoice, phoneTag: String?): String = when (choice) {
    WatchLanguageChoice.SameAsPhone ->
        stringResource(R.string.wear_language_same_as_phone_value, WatchLanguage.supported(phoneTag)?.let(WatchLanguage::nativeName) ?: WatchLanguage.systemName())
    WatchLanguageChoice.WatchSystem ->
        stringResource(R.string.wear_language_watch_value, WatchLanguage.systemName())
    is WatchLanguageChoice.Specific -> WatchLanguage.nativeName(choice.tag)
}

@Composable
fun SettingsScreen(
    languageSummary: String,
    lineStatus: String,
    extension: String?,
    onLanguage: () -> Unit,
    onSignOut: () -> Unit,
) {
    var confirmSignOut by remember { mutableStateOf(false) }
    AriaScreen(title = stringResource(R.string.wear_home_settings)) {
        item {
            AriaListRow(
                titleMaxLines = 2,
                title = stringResource(R.string.wear_settings_language),
                subtitle = languageSummary,
                onClick = onLanguage,
                leading = { RowIcon(Icons.Filled.Language) },
            )
        }
        item {
            // Informational: tapping does nothing, so it is not a button.
            AriaListRow(
                titleMaxLines = 2,
                title = if (extension.isNullOrBlank()) {
                    stringResource(R.string.wear_settings_line_status)
                } else {
                    stringResource(R.string.wear_settings_line_number, extension)
                },
                subtitle = lineStatus,
                onClick = {},
                leading = { RowIcon(Icons.Filled.Info) },
            )
        }
        item {
            AriaListRow(
                titleMaxLines = 2,
                title = stringResource(R.string.wear_sign_out),
                subtitle = null,
                onClick = { confirmSignOut = true },
                leading = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(22.dp)) },
                titleColor = MaterialTheme.colorScheme.error,
            )
        }
    }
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

@Composable
private fun RowIcon(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
}
