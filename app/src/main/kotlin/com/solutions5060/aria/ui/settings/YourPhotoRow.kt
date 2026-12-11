package com.solutions5060.aria.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.solutions5060.aria.R
import com.solutions5060.aria.directory.CompanyDirectory
import com.solutions5060.aria.directory.DirectoryRepository
import com.solutions5060.aria.ui.components.AriaListItem
import com.solutions5060.aria.ui.components.Avatar
import com.solutions5060.aria.ui.components.LocalSnackbarHostState
import com.solutions5060.aria.ui.components.rememberDirectoryPhoto
import com.solutions5060.aria.ui.theme.Sizes
import com.solutions5060.aria.ui.theme.Spacing

/**
 * Settings > Account > Your photo: the photo colleagues see beside the user's name in their directory,
 * on their calls and in their history. Chosen with the system photo picker (no storage permission),
 * resized here, and sent to the PBX; Remove takes it away. Shown only when the PBX has a directory.
 */
@Composable
fun YourPhotoRow(name: String, extensionId: String?) {
    val context = LocalContext.current.applicationContext
    val model = viewModel { MyPhotoViewModel(RepositoryPhotoActions { CompanyDirectory.repository(context) }) }
    val state by model.state.collectAsState()
    if (state.unsupported) return
    val directory by CompanyDirectory.state.collectAsState()
    val own = extensionId?.let { id -> directory.people.firstOrNull { it.extensionId == id } }
    val photo = rememberDirectoryPhoto(own, DirectoryRepository.MEDIUM)
    val hasPhoto = own?.photo != null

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

    AriaListItem(
        headline = stringResource(R.string.directory_your_photo),
        supporting = stringResource(R.string.directory_your_photo_desc),
        leading = { Avatar(name.ifBlank { null }, key = extensionId.orEmpty(), size = Sizes.avatar, photo = photo) },
        trailing = {
            if (state.busy) {
                CircularProgressIndicator(Modifier.padding(end = Spacing.md).size(24.dp))
            } else {
                Row {
                    if (hasPhoto) {
                        TextButton(onClick = { model.remove() }) {
                            Text(stringResource(R.string.directory_photo_remove), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    TextButton(
                        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    ) {
                        Text(stringResource(if (hasPhoto) R.string.directory_photo_change else R.string.directory_photo_choose))
                    }
                }
            }
        },
        onClick = if (state.busy) null else {
            { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        },
        onClickLabel = stringResource(if (hasPhoto) R.string.directory_photo_change else R.string.directory_photo_choose),
    )
}
