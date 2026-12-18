package com.solutions5060.aria.wear.number

import com.solutions5060.aria.wear.ui.components.AriaTimeText
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.Call
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.call.CallAvatar
import com.solutions5060.aria.wear.call.CallSubline
import com.solutions5060.aria.wear.call.CallerName
import com.solutions5060.aria.wear.call.hasRoomForCallArtwork
import com.solutions5060.aria.wear.ui.components.AriaEdgeButton

/**
 * One number: initials, the name (two lines at most) and number, a Message chip when
 * [onMessage] is given, and Call as the edge button: tap = [onCall], long-press = [onQuickCall].
 */
@Composable
fun NumberScreen(
    number: String,
    name: String?,
    onCall: () -> Unit,
    onQuickCall: () -> Unit,
    onMessage: (() -> Unit)?,
) {
    val formatted = PhoneFormat.display(number)
    // A fixed layout rather than a list: in a list the edge button only shows once the content is
    // scrolled to its end, and on a 41 mm round Call must be in view at once.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = maxWidth
        val small = side < 200.dp || (onMessage != null && !hasRoomForCallArtwork(side))
        AriaTimeText()
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = side * 0.1f, end = side * 0.1f, top = side * 0.12f, bottom = 62.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (!small) {
                CallAvatar(name = name, number = number, size = 36.dp)
                Spacer(Modifier.height(2.dp))
            }
            CallerName(if (name.isNullOrEmpty()) formatted else name, Modifier.weight(1f, fill = false))
            if (!name.isNullOrEmpty()) CallSubline(formatted)
            if (onMessage != null) {
                Spacer(Modifier.height(if (small) 2.dp else 4.dp))
                CompactButton(
                    onClick = onMessage,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    icon = { Icon(Icons.AutoMirrored.Filled.Message, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text(stringResource(R.string.wear_message)) },
                )
            }
        }
        AriaEdgeButton(
            text = stringResource(R.string.wear_call),
            icon = Icons.Filled.Call,
            onClick = onCall,
            onLongClick = onQuickCall,
            onLongClickLabel = stringResource(R.string.wear_call_quick),
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
