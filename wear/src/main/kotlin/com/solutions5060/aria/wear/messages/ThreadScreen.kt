package com.solutions5060.aria.wear.messages

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.messaging.DeliveryStatus
import com.solutions5060.aria.messaging.MessageNumbers
import com.solutions5060.aria.messaging.MessagingJson
import com.solutions5060.aria.messaging.PhoneLinks
import com.solutions5060.aria.messaging.ThreadMessage
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R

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
        onQuickReply = ::submit,
        onDictate = { dictate.launch(ReplyInput.intent(context, prompt)) },
    )
}

/** The thread as drawn from [state]'s thread, resting on Reply once messages are in. */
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
) {
    val thread = state.thread
    val rows = remember(thread) { thread?.let { rowsOf(it.messages) }.orEmpty() }
    val listState = rememberScalingLazyListState()
    // The newest message is at the bottom: start there.
    // The Reply item (and the reason a send failed, just above it) is the first one after the
    // header and the messages; the header is item 0 and a failed load adds one before it.
    val replyIndex = (if (state.threadLoadFailed) 1 else 0) + 1 + rows.size
    LaunchedEffect(rows.size, state.error) {
        if (rows.isNotEmpty()) listState.scrollToItem(replyIndex)
    }
    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (state.threadLoadFailed) {
                item { Failure(stringResource(R.string.wear_error_load), onTap = onRetry) }
            }
            item {
                Text(
                    text = PhoneFormat.display(number),
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            items(rows.size, key = { rows[it].key }) { i ->
                when (val row = rows[i]) {
                    is ThreadRow.Message -> MessageBubble(row.message)
                    is ThreadRow.Link -> FilledTonalButton(onClick = { onCall(row.number) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${stringResource(R.string.wear_call)} ${PhoneFormat.display(row.number)}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            // A short code cannot be replied to.
            if (!MessageNumbers.isShortCode(number)) {
                replyItems(
                    sending = state.sending,
                    error = state.error,
                    replying = replying,
                    problem = problem,
                    onStart = onStartReply,
                    onQuickReply = onQuickReply,
                    onDictate = onDictate,
                )
            }
        }
    }
}

@Composable
internal fun notSentText(reason: String): String =
    if (reason.isEmpty()) stringResource(R.string.wear_message_failed_generic) else stringResource(R.string.wear_message_failed, reason)

@Composable
internal fun Failure(text: String, onTap: (() -> Unit)? = null) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().let { if (onTap != null) it.clickable { onTap() } else it },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun MessageBubble(message: ThreadMessage) {
    val failed = message.status == DeliveryStatus.FAILED
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = if (message.outbound) 16.dp else 0.dp, end = if (message.outbound) 0.dp else 16.dp)
            .background(
                if (message.outbound) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(message.body.ifEmpty { "…" }, style = MaterialTheme.typography.bodySmall)
        Text(
            text = if (failed) {
                notSentText(message.errorMessage.orEmpty())
            } else {
                MessagingJson.displayTime(message.createdAt)
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Reply, then the quick replies above dictation and the keyboard. Shared by SMS threads and chat. */
internal fun ScalingLazyListScope.replyItems(
    sending: Boolean,
    error: String?,
    replying: Boolean,
    problem: Int?,
    onStart: () -> Unit,
    onQuickReply: (String) -> Unit,
    onDictate: () -> Unit,
    noTenant: Boolean = false,
) {
    // Beside Reply, where the list rests, so a refusal is read without scrolling.
    error?.let {
        item { Failure(if (noTenant) stringResource(R.string.wear_chat_not_set_up) else notSentText(it)) }
    }
    when {
        sending -> item {
            Text(stringResource(R.string.wear_message_sending), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
        !replying -> item {
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.wear_reply)) }
        }
        else -> {
            problem?.let { item { Failure(stringResource(it)) } }
            items(QuickReplies.DEFAULTS.size, key = { "quick|$it" }) { i ->
                val text = stringResource(QuickReplies.DEFAULTS[i])
                FilledTonalButton(onClick = { onQuickReply(text) }, modifier = Modifier.fillMaxWidth()) {
                    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            item {
                Button(onClick = onDictate, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.wear_reply_dictate), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
