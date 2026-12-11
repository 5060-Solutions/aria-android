package com.solutions5060.aria.wear.call

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import com.solutions5060.aria.wear.R
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Half the arc's sweep, in degrees either side of 3 o'clock. */
private const val HALF_SWEEP = 45f

/** Test tag of the volume arc. */
const val VOLUME_ARC_TAG = "volume_arc"

/**
 * The call volume as a curved level on the right edge of the round screen, drawn while the
 * crown changes it (in place of the system volume panel). [fraction] is 0 to 1; it fills from
 * the bottom up, with a speaker glyph at its top end.
 */
@Composable
fun VolumeArc(fraction: Float, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val percent = (fraction.coerceIn(0f, 1f) * 100).roundToInt()
    val description = stringResource(R.string.wear_volume_level, percent)
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        val stroke = 5.dp
        val inset = 5.dp
        Canvas(Modifier.fillMaxSize()) {
            val px = stroke.toPx()
            val pad = inset.toPx() + px / 2
            val topLeft = Offset(pad, pad)
            val arcSize = Size(size.width - 2 * pad, size.height - 2 * pad)
            val style = Stroke(width = px, cap = StrokeCap.Round)
            // Angles run clockwise from 3 o'clock: the track spans -45° (upper right) to 45°.
            drawArc(scheme.surfaceContainerHigh, -HALF_SWEEP, 2 * HALF_SWEEP, false, topLeft, arcSize, style = style)
            val sweep = 2 * HALF_SWEEP * fraction.coerceIn(0f, 1f)
            if (sweep > 0f) drawArc(scheme.primary, HALF_SWEEP, -sweep, false, topLeft, arcSize, style = style)
        }
        // The speaker sits on the rim just past the top end of the arc, clear of the caller's name.
        val radius = maxWidth / 2 - 16.dp
        val angle = Math.toRadians(-HALF_SWEEP.toDouble() - 13.0)
        Box(
            Modifier
                .align(Alignment.Center)
                .offset(x = radius * cos(angle).toFloat(), y = radius * sin(angle).toFloat()),
        ) {
            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(16.dp))
        }
    }
}
