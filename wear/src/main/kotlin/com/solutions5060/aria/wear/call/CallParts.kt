package com.solutions5060.aria.wear.call

import com.solutions5060.aria.wear.ui.WrapText
import com.solutions5060.aria.wear.directory.rememberWatchPhoto
import com.solutions5060.aria.directory.DirectoryEntry
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Watch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.wear.compose.material3.LocalTextStyle
import com.solutions5060.aria.wear.ui.FitText
import com.solutions5060.aria.wear.ui.fitsOneLine
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.wear.ui.components.InitialsAvatar

// On screens with another action or a device label, reserve two lines for the caller before
// drawing the artwork. A larger round can be just as tight as a 41 mm watch at large type.
@Composable
internal fun hasRoomForCallArtwork(side: Dp, minimum: Dp = SMALL_SCREEN): Boolean =
    side >= minimum * LocalDensity.current.fontScale.coerceAtLeast(1f)

/** Test tag of the caller's name on the call screens. */
const val CALLER_NAME_TAG = "caller_name"

/**
 * The caller's name as two set lines ([NameLines]), centered. It shrinks (17 sp down to 12 sp)
 * to fit the width and the height it is given before it would ever be cut, so a long name is
 * never clipped by the round screen.
 */
@Composable
fun CallerName(name: String, modifier: Modifier = Modifier, maxSize: TextUnit = 17.sp) {
    val (first, second) = NameLines.split(name)
    BasicText(
        text = if (second == null) first else "$first\n$second",
        modifier = modifier.testTag(CALLER_NAME_TAG).semantics { heading() },
        style = TextStyle(
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = maxSize,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            // Tight enough that two lines at 12 sp fit the call screens at the largest font size.
            lineHeight = 1.1.em,
        ),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = maxSize, stepSize = 0.5.sp),
    )
}

/** One 12 sp+ secondary line under the name (the number, "Already 1:27 in"). */
@Composable
fun CallSubline(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text = text,
        color = color,
        fontSize = 13.sp,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The caller's initials; [ringed] adds the green ring of the incoming call, [moving] the move badge. */
@Composable
fun CallAvatar(
    name: String?,
    number: String,
    size: Dp,
    ringed: Boolean = false,
    moving: Boolean = false,
    /** A colleague from the company directory: their photo replaces the initials when there is one. */
    colleague: DirectoryEntry? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val photo = rememberWatchPhoto(colleague)
    val face: @Composable (Dp) -> Unit = { faceSize ->
        if (photo != null) {
            Image(photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(faceSize).clip(CircleShape))
        } else {
            InitialsAvatar(name = name, number = number, size = faceSize, emphasized = true)
        }
    }
    Box {
        if (ringed) {
            Box(Modifier.border(2.dp, scheme.primary, CircleShape).padding(3.dp)) { face(size - 10.dp) }
        } else {
            face(size)
        }
        if (moving) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(scheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.SwapVert, contentDescription = null, tint = scheme.onPrimary, modifier = Modifier.size(12.dp))
            }
        }
    }
}

/**
 * The green "Moved from Pixel 9 Pro" chip of a call this watch pulled. When [text] does not fit on
 * one line (the largest system font size on a 41 mm round), it shows [short] (the device alone,
 * after the move icon) and still says [text] to a screen reader.
 */
@Composable
fun MovedChip(text: String, short: String = text) {
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        val style = LocalTextStyle.current.merge(fontSize = 12.sp)
        val shown = if (short == text || fitsOneLine(text, style, maxWidth - CHIP_CHROME)) text else short
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(scheme.primaryContainer)
                .padding(horizontal = 8.dp, vertical = 1.dp)
                .clearAndSetSemantics { contentDescription = text },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.SwapVert, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(14.dp))
            Box(Modifier.width(4.dp))
            FitText(shown, style = style, color = scheme.onPrimaryContainer)
        }
    }
}

/** The chip's padding and icon around its text. */
private val CHIP_CHROME = 8.dp + 14.dp + 4.dp + 8.dp

fun deviceIcon(kind: DeviceKind): ImageVector = when (kind) {
    DeviceKind.WATCH -> Icons.Filled.Watch
    DeviceKind.PHONE -> Icons.Filled.Smartphone
    DeviceKind.DESK -> Icons.Filled.Phone
    DeviceKind.COMPUTER -> Icons.Filled.Computer
}

/**
 * A full-width list row for the call screens: an icon, a title (two lines at most) and a 12 sp
 * subtitle that wraps, including device availability messages. [emphasized] fills it green (the one-tap move, the remembered Talk on choice);
 * a disabled row stays readable (at least 4.5:1) rather than fading out.
 */
@Composable
fun CallRow(
    title: String,
    subtitle: String?,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    enabled: Boolean = true,
    trailing: @Composable (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val container = if (emphasized) scheme.primary else scheme.surfaceContainer
    val content = if (emphasized) scheme.onPrimary else scheme.onSurface
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = scheme.surfaceContainerLow,
            disabledContentColor = scheme.outline,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        val tint = if (!enabled) scheme.outline else content
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            Box(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            WrapText(title, color = tint, style = LocalTextStyle.current.merge(fontSize = 15.sp, fontWeight = FontWeight.Medium), maxLines = 2)
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = if (!enabled) scheme.outline else if (emphasized) content else scheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = Int.MAX_VALUE,
                )
            }
        }
        if (trailing != null) {
            Box(Modifier.width(6.dp))
            trailing()
        }
    }
}

/** A row that only shows a value (Audio, when the route cannot be switched from here). */
@Composable
fun CallInfoRow(title: String, subtitle: String, icon: ImageVector) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(scheme.surfaceContainer)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = scheme.onSurface, modifier = Modifier.size(22.dp))
        Box(Modifier.width(10.dp))
        Column {
            Text(title, color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = scheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}
