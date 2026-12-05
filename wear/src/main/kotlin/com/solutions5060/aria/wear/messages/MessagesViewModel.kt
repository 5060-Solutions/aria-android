package com.solutions5060.aria.wear.messages

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.messaging.Conversation
import com.solutions5060.aria.messaging.DraftKeys
import com.solutions5060.aria.messaging.Inbox
import com.solutions5060.aria.messaging.MessageThread
import com.solutions5060.aria.messaging.MessagingJson
import com.solutions5060.aria.messaging.MessagingRepository
import com.solutions5060.aria.messaging.UnreadTracker
import com.solutions5060.aria.service.EnginePrefs
import com.solutions5060.aria.service.PbxApiClient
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

/**
 * [error] is null when fine; an empty string means a failure the PBX gave no reason for (the
 * screen words it in the user's language), otherwise it is the PBX's own message. [thread] holds
 * at most [MessagesViewModel.THREAD_MESSAGES] messages, newest first as the PBX sends them.
 * [chatAccess] is false when the PBX answered 403 for the chat list: Chat is then hidden entirely.
 * [chatFailed] says the chat list did not load (SMS is unaffected); [chats] then keeps what showed before.
 * [unread] holds [unreadKey]s. [loadFailed] says the last list load did not complete,
 * [threadLoadFailed] the last thread load.
 */
data class MessagesUiState(
    val inboxes: List<Inbox> = emptyList(),
    val conversations: Map<String, List<Conversation>> = emptyMap(),
    val chats: List<ChatPeer> = emptyList(),
    val chatAccess: Boolean = true,
    val chatFailed: Boolean = false,
    val thread: MessageThread? = null,
    val sending: Boolean = false,
    val error: String? = null,
    val unread: Set<String> = emptySet(),
    val loadFailed: Boolean = false,
    val threadLoadFailed: Boolean = false,
    val loaded: Boolean = false,
) {
    /** Every conversation of every inbox, newest first. */
    fun allConversations(): List<Pair<String, Conversation>> =
        conversations.flatMap { (didId, list) -> list.map { didId to it } }
            .sortedByDescending { (_, c) -> MessagingJson.epochMillis(c.lastAt) ?: Long.MIN_VALUE }
}

fun unreadKey(didId: String, number: String) = "$didId|$number"

class MessagesViewModel(
    private val repository: MessagingRepository,
    private val chat: ChatApi,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val unread: UnreadTracker = UnreadTracker(MemoryStore()),
    private val drafts: DraftKeys = DraftKeys(MemoryStore()),
    /** Told the unread count (SMS threads plus chat messages) after each load, for the tile. */
    private val onUnreadCount: (Int) -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow(MessagesUiState())
    val state: StateFlow<MessagesUiState> = _state.asStateFlow()

    /** One PBX load or send at a time, in the order asked: a late load never overwrites a send. */
    private val lock = Mutex()
    private var pendingSends = 0

    /** The thread on screen, as [unreadKey]: a sent reply is added to it only. */
    private var openKey: String? = null

    /** Loads the inboxes, their conversations and (when the PBX has it) the chat list. Each part loads on its own. */
    fun refresh() = launchWork(sends = false, clearsError = false) {
        var failed = false
        val inboxes = try {
            withContext(io) { repository.inboxes() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
            null
        }
        if (inboxes != null) {
            val conversations = LinkedHashMap<String, List<Conversation>>()
            for (inbox in inboxes) {
                try {
                    conversations[inbox.didId] = withContext(io) { repository.conversations(inbox.didId) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                    // Keeps what this inbox showed before rather than a false empty list.
                    _state.value.conversations[inbox.didId]?.let { conversations[inbox.didId] = it }
                }
            }
            val unreadNow = conversations.flatMap { (didId, list) ->
                unread.observe(didId, list).map { unreadKey(didId, it) }
            }.toSet()
            _state.update { it.copy(inboxes = inboxes, conversations = conversations, unread = unreadNow) }
        }
        // A chat failure is stated under the Chat header and never fails SMS or the refresh.
        var chatFailed = false
        var chatAccess = true
        val chats = try {
            withContext(io) { chat.conversations() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: NoChatAccessException) {
            chatAccess = false
            emptyList()
        } catch (_: Exception) {
            chatFailed = true
            _state.value.chats
        }
        _state.update { it.copy(chats = chats, chatAccess = chatAccess, chatFailed = chatFailed, loadFailed = failed, loaded = true) }
        // A partial SMS load would undercount, so only a complete one updates the tile. A chat failure
        // still reports, with the chat unread last known (zero if never loaded).
        if (!failed) onUnreadCount(_state.value.unread.size + chats.sumOf { it.unread })
    }

    /** Just the inboxes, for the number screen's Message button; a failure leaves the button out. */
    fun loadInboxes() = launchWork(sends = false, clearsError = false) {
        try {
            val inboxes = withContext(io) { repository.inboxes() }
            _state.update { it.copy(inboxes = inboxes) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No Message button; nothing to say on the number screen.
        }
    }

    /** Loads the thread with [number] on the inbox [didId] and marks it read. */
    fun openThread(didId: String, number: String) {
        val key = unreadKey(didId, number)
        _state.update { current ->
            // Another thread's messages must not show while this one loads.
            if (openKey == key) current else current.copy(thread = null, threadLoadFailed = false)
        }
        openKey = key
        launchWork(sends = false, clearsError = true) {
            try {
                val thread = withContext(io) { repository.thread(didId, number) }
                val shown = thread.copy(messages = thread.messages.take(THREAD_MESSAGES))
                shown.messages.firstOrNull()?.let { unread.markRead(didId, number, it.createdAt) }
                _state.update { it.copy(thread = shown, unread = it.unread - key, threadLoadFailed = false) }
                onUnreadCount(_state.value.unread.size + _state.value.chats.sumOf { it.unread })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(threadLoadFailed = true) }
            }
        }
    }

    /**
     * Sends [body] from the inbox to [number]. The Idempotency-Key is kept when the PBX gave no
     * answer, so a retry is not sent twice; any answer ends the draft.
     */
    fun reply(didId: String, number: String, body: String) {
        val text = body.trim()
        if (text.isEmpty()) return
        launchWork(sends = true, clearsError = true) {
            val key = drafts.current(didId, number, text)
            try {
                val sent = withContext(io) { repository.send(didId, number, text, emptyList(), key) }
                drafts.renew(didId, number)
                _state.update { current ->
                    val thread = current.thread
                    if (thread == null || openKey != unreadKey(didId, number)) {
                        current
                    } else {
                        current.copy(thread = thread.copy(messages = (listOf(sent) + thread.messages).take(THREAD_MESSAGES)))
                    }
                }
            } catch (e: PbxApiClient.HttpException) {
                if (DraftKeys.isDefinite(e.code)) drafts.renew(didId, number)
                throw e
            }
        }
    }

    private fun launchWork(sends: Boolean, clearsError: Boolean, block: suspend () -> Unit) {
        if (sends) {
            pendingSends++
            _state.update { it.copy(sending = true) }
        }
        viewModelScope.launch {
            lock.withLock {
                if (clearsError) _state.update { it.copy(error = null) }
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(error = notSentReason(e)) }
                } finally {
                    if (sends) {
                        pendingSends--
                        _state.update { it.copy(sending = pendingSends > 0) }
                    }
                }
            }
        }
    }

    companion object {
        const val THREAD_MESSAGES = 20
    }
}

/** A key-value store that lasts as long as the view model. */
class MemoryStore : UnreadTracker.Store {
    private val values = HashMap<String, String>()

    @Synchronized
    override fun get(key: String): String? = values[key]

    @Synchronized
    override fun put(key: String, value: String) {
        values[key] = value
    }
}

/**
 * Read state and draft keys in `aria_prefs`, the file signing out clears, so one account's
 * history never reads as another's.
 */
class PrefsMessageStore(context: Context) : UnreadTracker.Store {
    private val prefs = context.applicationContext.getSharedPreferences(EnginePrefs.NAME, Context.MODE_PRIVATE)

    override fun get(key: String): String? = prefs.getString(PREFIX + key, null)

    override fun put(key: String, value: String) {
        prefs.edit().putString(PREFIX + key, value).apply()
    }

    private companion object {
        const val PREFIX = "wear_msg|"
    }
}
