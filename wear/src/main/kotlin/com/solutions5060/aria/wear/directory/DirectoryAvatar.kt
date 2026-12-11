package com.solutions5060.aria.wear.directory

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.directory.DirectoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [entry]'s 96 px photo: the watch's copy at once, else fetched; null while loading or when there is none. */
@Composable
fun rememberWatchPhoto(entry: DirectoryEntry?): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val photo by produceState<ImageBitmap?>(null, entry?.extensionId, entry?.photo?.etag) {
        val e = entry?.takeIf { it.photo != null } ?: run {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            (WatchDirectory.cachedBitmap(context, e) ?: WatchDirectory.bitmap(context, e))?.asImageBitmap()
        }
    }
    return photo
}

/** A round directory photo; nothing at all when [entry] has none (the rows read fine without). */
@Composable
fun DirectoryAvatar(entry: DirectoryEntry?, size: Dp = 32.dp, modifier: Modifier = Modifier) {
    val photo = rememberWatchPhoto(entry) ?: return
    Image(
        bitmap = photo,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.size(size).clip(CircleShape),
    )
}
