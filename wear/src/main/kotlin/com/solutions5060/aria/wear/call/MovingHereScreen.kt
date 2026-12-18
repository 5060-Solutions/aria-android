package com.solutions5060.aria.wear.call

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Watch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.watch.WatchCallTake
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.components.AriaEdgeButton
import com.solutions5060.aria.wear.ui.components.AriaScreen

/**
 * "Moving here…": the watch has asked for one of the user's calls and waits for it, with a
 * ring of progress around the edge. If the call does not arrive, it says so and offers
 * Try again and Close.
 */
@Composable
fun MovingHereScreen(take: WatchCallTake, failed: Boolean, onTryAgain: () -> Unit, onClose: () -> Unit) {
    val name = take.name?.ifBlank { null } ?: PhoneFormat.display(take.remoteNumber)
    val from = take.fromLabel.ifBlank { null } ?: stringResource(R.string.wear_another_device)
    if (failed) {
        AriaScreen(
            edgeButton = {
                AriaEdgeButton(text = stringResource(R.string.wear_try_again), icon = Icons.Filled.Refresh, onClick = onTryAgain)
            },
        ) {
            item {
                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(28.dp))
            }
            item {
                Text(
                    stringResource(R.string.wear_moving_here_failed),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                )
            }
            item { CallerName(name, maxSize = 15.sp) }
            item {
                CallRow(title = stringResource(R.string.wear_close), subtitle = null, icon = null, onClick = onClose)
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = maxWidth
        CircularProgressIndicator(Modifier.fillMaxSize().padding(2.dp))
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = side * 0.14f, vertical = side * 0.16f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // This screen has no action buttons. The illustration can stay a little longer.
            if (hasRoomForCallArtwork(side, minimum = 180.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Smartphone, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                    Box(Modifier.width(10.dp))
                    Icon(Icons.Filled.SwapVert, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Box(Modifier.width(10.dp))
                    Icon(Icons.Filled.Watch, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.height(8.dp))
            }
            Text(
                stringResource(R.string.wear_moving_here),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
            Spacer(Modifier.height(4.dp))
            CallerName(name, Modifier.fillMaxWidth().weight(1f, fill = false), maxSize = 14.sp)
            Text(
                stringResource(R.string.wear_moving_here_from, from),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}
