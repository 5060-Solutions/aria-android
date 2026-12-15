package com.solutions5060.aria.wear.messages

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.items
import com.solutions5060.aria.messaging.DraftKeys
import com.solutions5060.aria.messaging.MessagingRepository
import com.solutions5060.aria.messaging.UnreadTracker
import com.solutions5060.aria.wear.glance.update
import com.solutions5060.aria.wear.glance.PrefsGlanceStore
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.components.AriaListRow
import com.solutions5060.aria.wear.ui.components.AriaScreen
import com.solutions5060.aria.wear.ui.components.ListAvatar
import com.solutions5060.aria.wear.ui.components.StateNote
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
                onUnreadCount = { count -> PrefsGlanceStore(app).update(app) { it.copy(unreadMessages = count) } },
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
    MessagesContent(state, onOpenThread, onOpenChat, onRetry = { model.refresh() })
}

@Composable
fun MessagesContent(
    state: MessagesUiState,
    onOpenThread: (didId: String, number: String) -> Unit,
    onOpenChat: (peerId: String) -> Unit,
    onRetry: () -> Unit,
) {
    val items = remember(state) { MessageList.merge(state) }

    if (!state.loaded) {
        Box(Modifier.fillMaxSize())
        return
    }

    AriaScreen(title = stringResource(R.string.wear_home_messages)) {
        // First, so a failed load says so without scrolling.
        if (state.loadFailed) {
            item { StateNote(stringResource(R.string.wear_error_load), onTap = onRetry, error = true) }
        }
        // Chat is listed unless this user has no access; its failure is stated once, above the list.
        if (state.chatAccess && state.chatFailed) {
            item { StateNote(stringResource(R.string.wear_chat_unavailable), onTap = onRetry, error = true) }
        }
        if (items.isEmpty() && !state.loadFailed) {
            item { StateNote(stringResource(R.string.wear_messages_empty)) }
        }
        items(items.size, key = { items[it].key }) { i ->
            when (val item = items[i]) {
                is MessageListItem.Sms -> {
                    val c = item.conversation
                    val preview = if (c.lastIsInbound) c.lastBody else stringResource(R.string.wear_messages_you_preview, c.lastBody)
                    AriaListRow(
                        title = PhoneFormat.display(c.remoteNumber),
                        subtitle = preview,
                        // A preview: the next screen shows it whole.
                        subtitlePreview = true,
                        onClick = { onOpenThread(item.didId, c.remoteNumber) },
                        leading = { ListAvatar(name = null, number = c.remoteNumber) },
                        unread = item.unread,
                    )
                }
                is MessageListItem.Chat -> {
                    val peer = item.peer
                    val name = peer.name.ifBlank { peer.number }
                    AriaListRow(
                        title = name,
                        subtitle = stringResource(R.string.wear_messages_chat_preview, peer.lastBody),
                        // A preview: the next screen shows it whole.
                        subtitlePreview = true,
                        onClick = { onOpenChat(peer.extensionId) },
                        leading = { ListAvatar(name = peer.name, number = peer.number) },
                        unread = item.unread,
                    )
                }
            }
        }
    }
}
