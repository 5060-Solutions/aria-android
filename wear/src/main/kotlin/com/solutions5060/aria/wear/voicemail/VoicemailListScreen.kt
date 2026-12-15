package com.solutions5060.aria.wear.voicemail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.items
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.voicemail.VoicemailJson
import com.solutions5060.aria.voicemail.VoicemailMessage
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.components.AriaListRow
import com.solutions5060.aria.wear.ui.components.AriaScreen
import com.solutions5060.aria.wear.ui.components.ListAvatar
import com.solutions5060.aria.wear.ui.components.StateNote

@Composable
fun VoicemailListScreen(onOpen: (id: String) -> Unit) {
    val model: VoicemailViewModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refresh() }
    VoicemailListContent(state, onOpen, onRetry = { model.refresh() })
}

@Composable
fun VoicemailListContent(state: VoicemailState, onOpen: (id: String) -> Unit, onRetry: () -> Unit) {
    val title = stringResource(R.string.wear_home_voicemail)
    when (val s = state) {
        VoicemailState.Loading -> Box(Modifier.fillMaxSize())
        VoicemailState.NoBox -> AriaScreen(title = title) { item { StateNote(stringResource(R.string.wear_voicemail_no_box)) } }
        is VoicemailState.Failed -> AriaScreen(title = title) {
            item { StateNote(stringResource(R.string.wear_error_load), onTap = onRetry) }
        }
        is VoicemailState.Loaded -> AriaScreen(title = title) {
            if (s.messages.isEmpty()) {
                item { StateNote(stringResource(R.string.wear_voicemail_empty)) }
            } else {
                // Unread first, each group keeping the PBX's newest-first order.
                items(s.messages.sortedBy { it.read }, key = { it.id }) { message -> VoicemailRow(message, onOpen) }
            }
        }
    }
}

@Composable
private fun VoicemailRow(message: VoicemailMessage, onOpen: (String) -> Unit) {
    val target = VoicemailCallBack.target(message.callerId)
    // Duration first, then what the message says; without a transcript, when it came in.
    val detail = message.transcription?.takeIf { it.isNotBlank() }?.let { "\u201C$it\u201D" }
        ?: VoicemailJson.displayTime(message.createdAt)
    AriaListRow(
        title = callerLabel(message),
        subtitle = "${VoicemailJson.displayDuration(message.durationSecs)} · $detail",
        // A preview: the next screen shows it whole.
        subtitlePreview = true,
        onClick = { onOpen(message.id) },
        leading = { ListAvatar(name = null, number = target.orEmpty()) },
        unread = !message.read,
    )
}

/** The caller as a person reads it: a formatted number, or "Unknown" when it was hidden. */
@Composable
internal fun callerLabel(message: VoicemailMessage): String {
    val target = VoicemailCallBack.target(message.callerId)
    return if (target == null) stringResource(R.string.wear_unknown_caller) else PhoneFormat.display(target)
}
