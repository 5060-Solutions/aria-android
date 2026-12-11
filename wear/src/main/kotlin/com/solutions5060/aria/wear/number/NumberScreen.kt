package com.solutions5060.aria.wear.number

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.Call
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.call.CallAvatar
import com.solutions5060.aria.wear.call.CallSubline
import com.solutions5060.aria.wear.call.CallerName
import com.solutions5060.aria.wear.ui.components.AriaEdgeButton
import com.solutions5060.aria.wear.ui.components.AriaScreen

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
    AriaScreen(
        edgeButton = {
            AriaEdgeButton(
                text = stringResource(R.string.wear_call),
                icon = Icons.Filled.Call,
                onClick = onCall,
                onLongClick = onQuickCall,
                onLongClickLabel = stringResource(R.string.wear_call_quick),
            )
        },
    ) {
        item { CallAvatar(name = name, number = number, size = 36.dp) }
        item { CallerName(if (name.isNullOrEmpty()) formatted else name) }
        if (!name.isNullOrEmpty()) {
            item { CallSubline(formatted) }
        }
        if (onMessage != null) {
            item {
                FilledTonalButton(
                    onClick = onMessage,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Message, contentDescription = null, modifier = Modifier.size(20.dp))
                    Box(Modifier.width(8.dp))
                    Text(stringResource(R.string.wear_message))
                }
            }
        }
    }
}
