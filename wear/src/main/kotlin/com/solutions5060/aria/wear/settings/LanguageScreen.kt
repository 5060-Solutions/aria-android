package com.solutions5060.aria.wear.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Watch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.components.AriaListRow
import com.solutions5060.aria.wear.ui.components.AriaScreen

/** The language picker; a pick is applied and saved at once. */
@Composable
fun LanguageRoute() {
    val context = LocalContext.current.applicationContext
    var choice by remember { mutableStateOf(WatchLanguage.choice(context)) }
    val phoneTag = remember { WatchLanguage.phoneTag(context) }
    LanguageScreen(
        choice = choice,
        phoneLanguage = WatchLanguage.supported(phoneTag)?.let(WatchLanguage::nativeName) ?: WatchLanguage.systemName(),
        watchLanguage = WatchLanguage.systemName(),
        onChoose = {
            choice = it
            WatchLanguage.setChoice(context, it)
        },
    )
}

@Composable
fun LanguageScreen(
    choice: WatchLanguageChoice,
    phoneLanguage: String,
    watchLanguage: String,
    onChoose: (WatchLanguageChoice) -> Unit,
) {
    AriaScreen(title = stringResource(R.string.wear_settings_language)) {
        item {
            AriaListRow(
                titleMaxLines = 2,
                title = stringResource(R.string.wear_language_same_as_phone),
                subtitle = phoneLanguage,
                onClick = { onChoose(WatchLanguageChoice.SameAsPhone) },
                leading = { RowIcon(Icons.Filled.PhoneAndroid) },
                trailing = if (choice == WatchLanguageChoice.SameAsPhone) ({ CheckMark() }) else null,
                selected = choice == WatchLanguageChoice.SameAsPhone,
            )
        }
        item {
            AriaListRow(
                titleMaxLines = 2,
                title = stringResource(R.string.wear_language_watch),
                subtitle = watchLanguage,
                onClick = { onChoose(WatchLanguageChoice.WatchSystem) },
                leading = { RowIcon(Icons.Filled.Watch) },
                trailing = if (choice == WatchLanguageChoice.WatchSystem) ({ CheckMark() }) else null,
                selected = choice == WatchLanguageChoice.WatchSystem,
            )
        }
        for (tag in WatchLanguage.SUPPORTED) {
            item {
                val picked = choice == WatchLanguageChoice.Specific(tag)
                AriaListRow(
                    titleMaxLines = 2,
                    title = WatchLanguage.nativeName(tag),
                    subtitle = null,
                    onClick = { onChoose(WatchLanguageChoice.Specific(tag)) },
                    trailing = if (picked) ({ CheckMark() }) else null,
                    selected = picked,
                )
            }
        }
        item {
            Text(
                text = stringResource(R.string.wear_language_footer),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun RowIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
}

@Composable
private fun CheckMark() {
    Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
}
