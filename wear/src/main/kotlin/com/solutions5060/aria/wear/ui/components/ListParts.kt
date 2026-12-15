package com.solutions5060.aria.wear.ui.components

import com.solutions5060.aria.wear.directory.rememberWatchPhoto
import com.solutions5060.aria.directory.DirectoryEntry
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text

/**
 * The leading avatar of a list row: the person's [Initials] on the green tonal fill, or a
 * neutral "#" disc when all there is is a number. A contact photo can replace this slot.
 */
@Composable
fun ListAvatar(name: String?, number: String, size: Dp = 32.dp, colleague: DirectoryEntry? = null) {
    // A colleague's directory photo when there is one, else initials, else "#".
    val photo = rememberWatchPhoto(colleague)
    if (photo != null) {
        Image(photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size).clip(CircleShape))
    } else if (Initials.of(name, number) != null) {
        InitialsAvatar(name = name, number = number, size = size, emphasized = true)
    } else {
        val scheme = MaterialTheme.colorScheme
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(scheme.surfaceContainerHigh)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text("#", color = scheme.onSurfaceVariant, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** A centered note inside a list: an empty or failed state; tappable when [onTap] is given. */
@Composable
fun StateNote(text: String, onTap: (() -> Unit)? = null, error: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .let { if (onTap != null) it.clickable { onTap() } else it }
            // Wide side padding: as the list's first item it sits where the round is narrowest.
            .padding(horizontal = 14.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) scheme.error else scheme.onSurface,
        textAlign = TextAlign.Center,
    )
}
