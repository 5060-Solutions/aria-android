package com.solutions5060.aria.wear.messages

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.messaging.DraftKeys
import com.solutions5060.aria.messaging.MessagingJson
import com.solutions5060.aria.messaging.MessagingRepository
import com.solutions5060.aria.messaging.UnreadTracker
import com.solutions5060.aria.wear.glance.GlanceUpdates
import com.solutions5060.aria.wear.glance.PrefsGlanceStore
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import kotlinx.coroutines.Dispatchers

internal fun chatApi(app: Application): ChatApi =
    ChatApi(WatchApi.client(app), WatchApi.auth(app)) { WatchAccountStore(app).tenantId() }

private fun activityOf(context: Context): ComponentActivity? =
    generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<ComponentActivity>().firstOrNull()

/**
 * One MessagesViewModel for the list, a thread and the number screen's Message button, so a
 * thread opens on state that is already loaded.
 */
@Composable
internal fun messagesModel(): MessagesViewModel {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val store = PrefsMessageStore(app)
            return MessagesViewModel(
                MessagingRepository(WatchApi.client(app), WatchApi.auth(app)),
                chatApi(app),
                Dispatchers.IO,
                UnreadTracker(store),
                DraftKeys(store),
                onUnreadCount = { count ->
                    val glance = PrefsGlanceStore(app)
                    if (glance.load().unreadMessages != count) {
                        glance.save(glance.load().copy(unreadMessages = count))
                        GlanceUpdates.request(app)
                    }
                },
            ) as T
        }
    }
    val owner = activityOf(context)
    return if (owner != null) viewModel(owner, factory = factory) else viewModel(factory = factory)
}

@Composable
fun MessagesScreen(onOpenThread: (didId: String, number: String) -> Unit, onOpenChat: (peerId: String) -> Unit) {
    val model = messagesModel()
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refresh() }
    val conversations = remember(state.conversations) { state.allConversations() }
    val chats = state.chats.orEmpty()

    if (!state.loaded) {
        Box(Modifier.fillMaxSize())
        return
    }
    if (conversations.isEmpty() && chats.isEmpty()) {
        val failed = state.loadFailed
        Box(
            Modifier.fillMaxSize().let { if (failed) it.clickable { model.refresh() } else it }.padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(if (failed) R.string.wear_error_load else R.string.wear_messages_empty),
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    val listState = rememberScalingLazyListState()
    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
            // First, so a failed load says so without scrolling.
            if (state.loadFailed) {
                item {
                    Text(
                        text = stringResource(R.string.wear_error_load),
                        modifier = Modifier.fillMaxWidth().clickable { model.refresh() },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            items(conversations.size, key = { i -> unreadKey(conversations[i].first, conversations[i].second.remoteNumber) }) { i ->
                val (didId, conversation) = conversations[i]
                val weight = if (unreadKey(didId, conversation.remoteNumber) in state.unread) FontWeight.Bold else FontWeight.Normal
                Button(
                    onClick = { onOpenThread(didId, conversation.remoteNumber) },
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(PhoneFormat.display(conversation.remoteNumber), fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    secondaryLabel = {
                        Text(
                            "${MessagingJson.displayTime(conversation.lastAt)} · ${conversation.lastBody}",
                            fontWeight = weight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
            // Chat only when the PBX can list conversations.
            if (chats.isNotEmpty()) {
                item { ListHeader { Text(stringResource(R.string.wear_messages_chat)) } }
                items(chats.size, key = { i -> "chat|" + chats[i].extensionId }) { i ->
                    val peer = chats[i]
                    val weight = if (peer.unread > 0) FontWeight.Bold else FontWeight.Normal
                    Button(
                        onClick = { onOpenChat(peer.extensionId) },
                        modifier = Modifier.fillMaxWidth(),
                        label = {
                            Text(peer.name.ifBlank { peer.number }, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        secondaryLabel = { Text(peer.lastBody, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
    }
}
