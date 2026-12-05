package com.solutions5060.aria.wear.voicemail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.voicemail.VoicemailJson
import com.solutions5060.aria.voicemail.VoicemailMessage
import com.solutions5060.aria.wear.R

@Composable
fun VoicemailListScreen(onOpen: (id: String) -> Unit) {
    val model: VoicemailViewModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refresh() }
    VoicemailListContent(state, onOpen, onRetry = { model.refresh() })
}

@Composable
fun VoicemailListContent(state: VoicemailState, onOpen: (id: String) -> Unit, onRetry: () -> Unit) {
    when (val s = state) {
        VoicemailState.Loading -> Box(Modifier.fillMaxSize())
        VoicemailState.NoBox -> Message(stringResource(R.string.wear_voicemail_no_box), null)
        is VoicemailState.Failed -> Message(stringResource(R.string.wear_error_load), onRetry)
        is VoicemailState.Loaded -> if (s.messages.isEmpty()) {
            Message(stringResource(R.string.wear_voicemail_empty), null)
        } else {
            // Unread first, each group keeping the PBX's newest-first order.
            val ordered = s.messages.sortedBy { it.read }
            // No header: the first item rests in the center, not half under the clock.
            val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
            ScreenScaffold(scrollState = listState) {
                ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth(), autoCentering = AutoCenteringParams(itemIndex = 0)) {
                    items(ordered, key = { it.id }) { message -> VoicemailRow(message, onOpen) }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String, onTap: (() -> Unit)?) {
    Box(
        Modifier.fillMaxSize().let { if (onTap != null) it.clickable { onTap() } else it }.padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, textAlign = TextAlign.Center)
    }
}

@Composable
private fun VoicemailRow(message: VoicemailMessage, onOpen: (String) -> Unit) {
    val weight = if (message.read) FontWeight.Normal else FontWeight.Bold
    Button(
        onClick = { onOpen(message.id) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(callerLabel(message), fontWeight = weight, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = {
            Text(
                "${VoicemailJson.displayTime(message.createdAt)} · ${VoicemailJson.displayDuration(message.durationSecs)}",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

/** The caller as a person reads it: a formatted number, or "Unknown" when it was hidden. */
@Composable
internal fun callerLabel(message: VoicemailMessage): String {
    val target = VoicemailCallBack.target(message.callerId)
    return if (target == null) stringResource(R.string.wear_unknown_caller) else PhoneFormat.display(target)
}
