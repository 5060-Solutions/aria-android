package com.solutions5060.aria.wear.messages

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Mic
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.messaging.DeliveryStatus
import com.solutions5060.aria.messaging.MessageNumbers
import com.solutions5060.aria.messaging.MessagingJson
import com.solutions5060.aria.messaging.PhoneLinks
import com.solutions5060.aria.messaging.ThreadMessage
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.components.AriaEdgeButton
import com.solutions5060.aria.wear.ui.components.AriaScreen
import com.solutions5060.aria.wear.ui.components.StateNote

/** One line of the thread: a message, or a number found in the message above it. */
private sealed interface ThreadRow {
    val key: String

    data class Message(val message: ThreadMessage) : ThreadRow {
        override val key get() = message.id
    }

    data class Link(val messageId: String, val number: String) : ThreadRow {
        override val key get() = "$messageId|$number"
    }
}

/** Oldest first, with a row under each message for every number it holds. */
private fun rowsOf(newestFirst: List<ThreadMessage>): List<ThreadRow> =
    newestFirst.asReversed().flatMap { message ->
        listOf<ThreadRow>(ThreadRow.Message(message)) +
            PhoneLinks.find(message.body).map { it.number }.distinct().map { ThreadRow.Link(message.id, it) }
    }

/** The number tapped in a message goes to the Talk on picker through [onCall], which checks emergency numbers first. */
@Composable
fun ThreadScreen(didId: String, number: String, onCall: (String) -> Unit) {
    val model = messagesModel()
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(didId, number) {
        model.openThread(didId, number)
        WatchMessageNotifier.cancel(context, didId, number)
    }
    val thread = state.thread
    var replying by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val prompt = stringResource(R.string.wear_reply)

    fun submit(text: String) {
        val found = QuickReplies.problem(text, thread?.optedOut == true)
        problem = found
        if (found == null) {
            replying = false
            model.reply(didId, number, text)
        }
    }

    val dictate = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        // Canceled input says nothing: the user backed out.
        ReplyInput.result(result.data)?.let(::submit)
    }

    ThreadContent(
        number = number,
        state = state,
        replying = replying,
        problem = problem,
        onRetry = { model.openThread(didId, number) },
        onCall = onCall,
        onStartReply = { replying = true },
        onCancelReply = {
            replying = false
            problem = null
        },
        onQuickReply = ::submit,
        onDictate = { dictate.launch(ReplyInput.intent(context, prompt)) },
    )
}

/** The thread as drawn from [state]'s thread, resting on the newest message with Reply below. */
@Composable
fun ThreadContent(
    number: String,
    state: MessagesUiState,
    replying: Boolean,
    problem: Int?,
    onRetry: () -> Unit,
    onCall: (String) -> Unit,
    onStartReply: () -> Unit,
    onQuickReply: (String) -> Unit,
    onDictate: () -> Unit,
    onCancelReply: () -> Unit = {},
) {
    BackHandler(enabled = replying, onBack = onCancelReply)
    if (replying) {
        ReplyContent(problem = problem, onQuickReply = onQuickReply, onDictate = onDictate)
        return
    }
    val thread = state.thread
    val rows = remember(thread) { thread?.let { rowsOf(it.messages) }.orEmpty() }
    val listState = rememberScalingLazyListState()
    // A short code cannot be replied to.
    val canReply = !MessageNumbers.isShortCode(number)
    val itemCount = (if (state.threadLoadFailed) 1 else 0) + rows.size +
        (if (state.error != null) 1 else 0) + (if (state.sending) 1 else 0)
    // The newest message is at the bottom: start there.
    LaunchedEffect(rows.size, state.error, state.sending) {
        if (itemCount > 0) listState.scrollToItem(itemCount - 1)
    }
    AriaScreen(
        title = PhoneFormat.display(number),
        edgeButton = if (canReply && !state.sending) {
            { AriaEdgeButton(text = stringResource(R.string.wear_reply), icon = Icons.AutoMirrored.Filled.Reply, onClick = onStartReply) }
        } else {
            null
        },
        listState = listState,
    ) {
        if (state.threadLoadFailed) {
            item { StateNote(stringResource(R.string.wear_error_load), onTap = onRetry, error = true) }
        }
        items(rows.size, key = { rows[it].key }) { i ->
            when (val row = rows[i]) {
                is ThreadRow.Message -> MessageBubble(row.message)
                is ThreadRow.Link -> FilledTonalButton(
                    onClick = { onCall(row.number) },
                    modifier = Modifier.fillMaxWidth(),
                    icon = { Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(20.dp)) },
                ) {
                    Text("${stringResource(R.string.wear_call)} ${PhoneFormat.display(row.number)}", maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        sendStatusItems(sending = state.sending, error = state.error)
    }
}

@Composable
internal fun notSentText(reason: String): String =
    if (reason.isEmpty()) stringResource(R.string.wear_message_failed_generic) else stringResource(R.string.wear_message_failed, reason)

@Composable
private fun MessageBubble(message: ThreadMessage) {
    Bubble(
        text = message.body.ifEmpty { "…" },
        outbound = message.outbound,
        failure = if (message.status == DeliveryStatus.FAILED) notSentText(message.errorMessage.orEmpty()) else null,
    )
}

/**
 * One chat bubble: inbound (#252B27) on the left, outbound (#005138) on the right, each hugging
 * its text. A [failure] reads in light red under the bubble, on black.
 */
@Composable
internal fun Bubble(text: String, outbound: Boolean, failure: String? = null) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (outbound) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = text,
            modifier = Modifier
                .background(
                    if (outbound) scheme.primaryContainer else scheme.surfaceContainerHigh,
                    RoundedCornerShape(16.dp),
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            color = if (outbound) scheme.onPrimaryContainer else scheme.onSurface,
            fontSize = 14.sp,
        )
        if (failure != null) {
            Text(
                text = failure,
                modifier = Modifier.padding(horizontal = 4.dp),
                color = scheme.error,
                fontSize = 12.sp,
                textAlign = if (outbound) TextAlign.End else TextAlign.Start,
            )
        }
    }
}

/** The send in progress, or why the last one failed, after the newest message. */
internal fun ScalingLazyListScope.sendStatusItems(sending: Boolean, error: String?, noTenant: Boolean = false) {
    error?.let {
        item { StateNote(if (noTenant) stringResource(R.string.wear_chat_not_set_up) else notSentText(it), error = true) }
    }
    if (sending) item { StateNote(stringResource(R.string.wear_message_sending)) }
}

/**
 * The reply screen: dictation or the keyboard first (the primary action), then quick replies.
 * Shared by SMS threads and chat.
 */
@Composable
internal fun ReplyContent(problem: Int?, onQuickReply: (String) -> Unit, onDictate: () -> Unit) {
    val quick = QuickReplies.DEFAULTS.map { stringResource(it) }
    AriaScreen(title = stringResource(R.string.wear_reply)) {
        item {
            Button(
                onClick = onDictate,
                modifier = Modifier.fillMaxWidth(),
                icon = { Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(20.dp)) },
            ) {
                Text(stringResource(R.string.wear_reply_dictate), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        problem?.let { item { StateNote(stringResource(it), error = true) } }
        var i = 0
        while (i < quick.size) {
            val text = quick[i]
            // Two short answers (Yes, No) share a row; the rest take the full width.
            val next = quick.getOrNull(i + 1)
            if (text.length <= SHORT_REPLY && next != null && next.length <= SHORT_REPLY) {
                item(key = "quick|$i") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QuickChip(text, onQuickReply, Modifier.weight(1f))
                        QuickChip(next, onQuickReply, Modifier.weight(1f))
                    }
                }
                i += 2
            } else {
                item(key = "quick|$i") { QuickChip(text, onQuickReply, Modifier.fillMaxWidth()) }
                i += 1
            }
        }
    }
}

private const val SHORT_REPLY = 4

@Composable
private fun QuickChip(text: String, onQuickReply: (String) -> Unit, modifier: Modifier) {
    FilledTonalButton(onClick = { onQuickReply(text) }, modifier = modifier) {
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
