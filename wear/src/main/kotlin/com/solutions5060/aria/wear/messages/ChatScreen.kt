package com.solutions5060.aria.wear.messages

import android.app.Application
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.messaging.DraftKeys
import com.solutions5060.aria.messaging.MessagingJson
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** [error] as in [MessagesUiState]: null when fine, empty for a failure without a reason. */
data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val sending: Boolean = false,
    val error: String? = null,
    /** The account has no tenant id: the screen says chat is not set up rather than blaming the connection. */
    val noTenant: Boolean = false,
    val loadFailed: Boolean = false,
)

/** One internal chat conversation, oldest message first. */
class ChatViewModel(
    private val chat: ChatApi,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The client message id of the message being sent to each peer, kept like the SMS Idempotency-Key. */
    private val drafts: DraftKeys = DraftKeys(MemoryStore()),
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()
    private val lock = Mutex()
    private var pendingSends = 0

    /** The text each peer's unanswered send carried: other text is a new message and gets a new id (after a restart the stored id is kept). */
    private val unclear = HashMap<String, String>()

    fun open(peerId: String) {
        viewModelScope.launch {
            lock.withLock {
                try {
                    val loaded = withContext(io) { chat.messages(peerId) }.sortedBy { MessagingJson.epochMillis(it.createdAt) ?: 0L }
                    _state.update { it.copy(messages = loaded, loadFailed = false) }
                    // Best effort: a failed read mark leaves the message unread, nothing more.
                    for (message in loaded) {
                        if (message.fromExtensionId == peerId && !message.read) {
                            try {
                                withContext(io) { chat.markRead(message.id) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                break
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _state.update { it.copy(loadFailed = true) }
                }
            }
        }
    }

    fun send(peerId: String, body: String) {
        val text = body.trim()
        if (text.isEmpty()) return
        pendingSends++
        _state.update { it.copy(sending = true) }
        viewModelScope.launch {
            lock.withLock {
                _state.update { it.copy(error = null, noTenant = false) }
                if (unclear[peerId]?.let { it != text } == true) drafts.renew(CHAT_DRAFT, peerId)
                val clientMessageId = drafts.current(CHAT_DRAFT, peerId)
                try {
                    // A 200 (the PBX already had it) and a 201 both come back as the message.
                    val sent = withContext(io) { chat.send(peerId, text, clientMessageId) }
                    unclear.remove(peerId)
                    drafts.renew(CHAT_DRAFT, peerId)
                    _state.update { it.copy(messages = it.messages + sent) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: NoTenantException) {
                    _state.update { it.copy(error = "", noTenant = true) }
                } catch (e: Exception) {
                    // Only an answer ends the draft; no answer or a 5xx may have been stored, so a retry reuses the id.
                    if (e is PbxApiClient.HttpException && DraftKeys.isDefinite(e.code)) {
                        unclear.remove(peerId)
                        drafts.renew(CHAT_DRAFT, peerId)
                    } else {
                        unclear[peerId] = text
                    }
                    _state.update { it.copy(error = notSentReason(e)) }
                } finally {
                    pendingSends--
                    _state.update { it.copy(sending = pendingSends > 0) }
                }
            }
        }
    }
}

/** The inbox part of the [DraftKeys] key, which for chat has no DID. */
private const val CHAT_DRAFT = "chat"

@Composable
fun ChatScreen(peerId: String) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val factory = remember {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ChatViewModel(chatApi(app), drafts = DraftKeys(PrefsMessageStore(app))) as T
        }
    }
    val model: ChatViewModel = viewModel(factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    // The peer's name comes from the list the Messages screen already loaded.
    val peers = messagesModel().state.collectAsStateWithLifecycle().value.chats
    val title = peers.firstOrNull { it.extensionId == peerId }?.let { it.name.ifBlank { it.number } }
        ?: stringResource(R.string.wear_messages_chat)
    LaunchedEffect(peerId) { model.open(peerId) }

    var replying by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val prompt = stringResource(R.string.wear_reply)

    fun submit(text: String) {
        // Chat is not SMS: only an empty reply is refused, with no segment limit.
        val found = if (text.isBlank()) R.string.wear_reply_empty else null
        problem = found
        if (found == null) {
            replying = false
            model.send(peerId, text)
        }
    }

    val dictate = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        ReplyInput.result(result.data)?.let(::submit)
    }

    ChatContent(
        peerId = peerId,
        title = title,
        state = state,
        replying = replying,
        problem = problem,
        onRetry = { model.open(peerId) },
        onStartReply = { replying = true },
        onQuickReply = ::submit,
        onDictate = { dictate.launch(ReplyInput.intent(context, prompt)) },
    )
}

/** The conversation as drawn, resting on Reply once messages are in. */
@Composable
fun ChatContent(
    peerId: String,
    title: String,
    state: ChatUiState,
    replying: Boolean,
    problem: Int?,
    onRetry: () -> Unit,
    onStartReply: () -> Unit,
    onQuickReply: (String) -> Unit,
    onDictate: () -> Unit,
) {
    val listState = rememberScalingLazyListState()
    // The Reply item (and the reason a send failed, just above it) follows the header and the messages.
    val replyIndex = (if (state.loadFailed) 1 else 0) + 1 + state.messages.size
    LaunchedEffect(state.messages.size, state.error) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(replyIndex)
    }
    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (state.loadFailed) item { Failure(stringResource(R.string.wear_error_load), onTap = onRetry) }
            item {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            items(state.messages.size, key = { state.messages[it].id }) { i ->
                val message = state.messages[i]
                val mine = message.fromExtensionId != peerId
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = if (mine) 16.dp else 0.dp, end = if (mine) 0.dp else 16.dp)
                        .background(
                            if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(message.body, style = MaterialTheme.typography.bodySmall)
                    Text(
                        MessagingJson.displayTime(message.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            replyItems(
                sending = state.sending,
                error = state.error,
                noTenant = state.noTenant,
                replying = replying,
                problem = problem,
                onStart = onStartReply,
                onQuickReply = onQuickReply,
                onDictate = onDictate,
            )
        }
    }
}
