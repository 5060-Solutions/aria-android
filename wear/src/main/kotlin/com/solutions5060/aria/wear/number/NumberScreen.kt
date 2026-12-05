package com.solutions5060.aria.wear.number

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R

/** Call is tap = [onCall], long-press = [onQuickCall]. Message shows only when [onMessage] is given. */
@Composable
fun NumberScreen(
    number: String,
    name: String?,
    onCall: () -> Unit,
    onQuickCall: () -> Unit,
    onMessage: (() -> Unit)?,
) {
    val formatted = PhoneFormat.display(number)
    val listState = rememberScalingLazyListState()
    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Text(
                    text = if (name.isNullOrEmpty()) formatted else name,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!name.isNullOrEmpty()) {
                item {
                    Text(
                        text = formatted,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
            item {
                Button(onClick = onCall, onLongClick = onQuickCall, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.wear_call))
                }
            }
            if (onMessage != null) {
                item {
                    FilledTonalButton(onClick = onMessage, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.wear_message))
                    }
                }
            }
        }
    }
}
