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
import java.time.OffsetDateTime

/** [error] as in [MessagesUiState]: null when fine, empty for a failure without a reason. */
data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val sending: Boolean = false,
    val error: String? = null,
    val loadFailed: Boolean = false,
)

/** One internal chat conversation, oldest message first. */
class ChatViewModel(
    private val chat: ChatApi,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()
    private val lock = Mutex()

    fun open(peerId: String) {
        viewModelScope.launch {
            lock.withLock {
                try {
                    val loaded = withContext(io) { chat.messages(peerId) }.sortedBy { instant(it.createdAt) }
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
        _state.update { it.copy(sending = true) }
        viewModelScope.launch {
            lock.withLock {
                _state.update { it.copy(error = null) }
                try {
                    val sent = withContext(io) { chat.send(peerId, text) }
                    _state.update { it.copy(messages = it.messages + sent) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val reason = if (e is PbxApiClient.HttpException && e.message != "HTTP ${e.code}") e.message.orEmpty() else ""
                    _state.update { it.copy(error = reason) }
                } finally {
                    _state.update { it.copy(sending = false) }
                }
            }
        }
    }

    private fun instant(value: String): Long = try {
        OffsetDateTime.parse(value).toInstant().toEpochMilli()
    } catch (_: Exception) {
        0L
    }
}

@Composable
fun ChatScreen(peerId: String) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val factory = remember {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ChatViewModel(chatApi(app)) as T
        }
    }
    val model: ChatViewModel = viewModel(factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    // The peer's name comes from the list the Messages screen already loaded.
    val peers = messagesModel().state.collectAsStateWithLifecycle().value.chats.orEmpty()
    val title = peers.firstOrNull { it.extensionId == peerId }?.let { it.name.ifBlank { it.number } }
        ?: stringResource(R.string.wear_messages_chat)
    LaunchedEffect(peerId) { model.open(peerId) }

    val listState = rememberScalingLazyListState()
    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(state.messages.size)
    }
    var replying by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val prompt = stringResource(R.string.wear_reply)

    fun submit(text: String) {
        val found = QuickReplies.problem(text, optedOut = false)
        problem = found
        if (found == null) {
            replying = false
            model.send(peerId, text)
        }
    }

    val dictate = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        ReplyInput.result(result.data)?.let(::submit)
    }

    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            state.error?.let { reason -> item { Failure(notSentText(reason)) } }
            if (state.loadFailed) item { Failure(stringResource(R.string.wear_error_load), onTap = { model.open(peerId) }) }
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
                replying = replying,
                problem = problem,
                onStart = { replying = true },
                onQuickReply = ::submit,
                onDictate = { dictate.launch(ReplyInput.intent(context, prompt)) },
            )
        }
    }
}
