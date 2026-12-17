package com.solutions5060.aria.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.R
import com.solutions5060.aria.ui.components.AriaIcon
import com.solutions5060.aria.ui.components.AriaListItem
import com.solutions5060.aria.ui.components.LocalSnackbarHostState
import com.solutions5060.aria.ui.components.RowIcon
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.Spacing

/**
 * Settings > Account > Your photo: the photo colleagues see beside the user's name in their directory,
 * on their calls and in their history. Chosen with the system photo picker (no storage permission),
 * resized here, and sent to the PBX; Remove takes it away. Shown only when the PBX has a directory.
 */
@Composable
internal fun YourPhotoRow(model: MyPhotoViewModel, hasPhoto: Boolean) {
    val context = LocalContext.current.applicationContext
    val state by model.state.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.set { PhotoResize.prepare(context, uri) }
    }

    val snackbar = LocalSnackbarHostState.current
    val errorText = state.error?.let {
        stringResource(
            when (it) {
                PhotoError.UNREADABLE, PhotoError.NOT_AN_IMAGE -> R.string.directory_photo_err_not_image
                PhotoError.TOO_LARGE -> R.string.directory_photo_err_too_large
                PhotoError.FAILED -> R.string.directory_photo_err_failed
            },
        )
    }
    LaunchedEffect(errorText) {
        if (errorText != null) {
            snackbar.showSnackbar(errorText)
            model.dismissError()
        }
    }

    PhotoActions(
        hasPhoto = hasPhoto,
        busy = state.busy,
        onChoose = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onRemove = model::remove,
    )
}

/** Keep editing out of the profile summary. Removal always needs confirmation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhotoActions(hasPhoto: Boolean, busy: Boolean, onChoose: () -> Unit, onRemove: () -> Unit) {
    var options by remember { mutableStateOf(false) }
    var confirming by remember(hasPhoto) { mutableStateOf(false) }
    AriaListItem(
        headline = stringResource(R.string.directory_your_photo),
        leading = { RowIcon(AriaIcons.Camera) },
        trailing = {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp))
            else AriaIcon(AriaIcons.ChevronRight, null)
        },
        onClick = if (busy) null else { { options = true } },
    )
    if (options && !busy) {
        ModalBottomSheet(onDismissRequest = { options = false }) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.screen)
                    .padding(bottom = Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(stringResource(R.string.directory_your_photo), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.directory_your_photo_desc),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                AriaListItem(
                    headline = stringResource(if (hasPhoto) R.string.directory_photo_change else R.string.directory_photo_choose),
                    leading = { RowIcon(AriaIcons.Photo) },
                    onClick = {
                        options = false
                        onChoose()
                    },
                )
                if (hasPhoto) AriaListItem(
                    headline = stringResource(R.string.directory_photo_remove),
                    headlineColor = MaterialTheme.colorScheme.error,
                    leading = { AriaIcon(AriaIcons.Delete, null, tint = MaterialTheme.colorScheme.error) },
                    onClick = {
                        options = false
                        confirming = true
                    },
                )
            }
        }
    }
    if (confirming && !busy) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.settings_remove_photo_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onRemove()
                }) {
                    Text(stringResource(R.string.directory_photo_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}
