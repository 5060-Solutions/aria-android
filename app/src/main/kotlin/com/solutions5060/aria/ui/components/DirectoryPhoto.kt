package com.solutions5060.aria.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.solutions5060.aria.directory.CompanyDirectory
import com.solutions5060.aria.directory.DirectoryEntry
import com.solutions5060.aria.directory.DirectoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [entry]'s company directory photo in [size] px: the copy on the device at once when there is one,
 * else fetched. Null while loading, for an entry without a photo, and for a null [entry].
 */
@Composable
fun rememberDirectoryPhoto(entry: DirectoryEntry?, size: Int = DirectoryRepository.SMALL): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val photo by produceState<ImageBitmap?>(null, entry?.extensionId, entry?.photo?.etag, size) {
        val e = entry?.takeIf { it.photo != null } ?: run {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            (CompanyDirectory.cachedBitmap(context, e, size) ?: CompanyDirectory.bitmap(context, e, size))?.asImageBitmap()
        }
    }
    return photo
}
