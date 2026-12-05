package com.solutions5060.aria.wear.call

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.FitText

/** The ring: who is calling, Answer and Decline. Nothing else (no "answer on phone", no Move). */
@Composable
fun IncomingCallScreen(call: WatchCall, onAnswer: () -> Unit, onDecline: () -> Unit) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 18.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.wear_incoming_call),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = IncomingCallNotification.title(context, call),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (call.remoteName != null && call.originate == null) {
                Text(
                    text = PhoneFormat.display(call.remote),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Answer and Decline shrink their words to fit rather than end in an ellipsis.
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = onDecline,
                    modifier = Modifier.weight(1f),
                    contentPadding = ButtonPadding,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    FitText(stringResource(R.string.wear_decline), Modifier.fillMaxWidth())
                }
                Button(onClick = onAnswer, modifier = Modifier.weight(1f), contentPadding = ButtonPadding) {
                    FitText(stringResource(R.string.wear_answer), Modifier.fillMaxWidth())
                }
            }
        }
    }
}

private val ButtonPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
