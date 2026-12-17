package com.solutions5060.aria.messaging

import android.content.Context
import android.util.Log
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Text messages while the app is in the foreground: one event socket
 * ([MessagingLive]), the unread total for the Messages tab badge, and the
 * events the screens reload from. [run] is collected only while the app is
 * started, so nothing is held open in the background (a push wakes it then).
 */
object MessagesMonitor {

    private const val TAG = "MessagesMonitor"

    private val lock = Mutex()
    private val generation = java.util.concurrent.atomic.AtomicLong()
    private val _hasInbox = MutableStateFlow<Boolean?>(null)
    val hasInbox: StateFlow<Boolean?> = _hasInbox.asStateFlow()
    private val _unread = MutableStateFlow(0)
    val unread: StateFlow<Int> = _unread.asStateFlow()

    private val _events = MutableSharedFlow<SmsEvent>(extraBufferCapacity = 16)

    /** Every `sms_received` the socket delivers; screens reload what it names. */
    val events: SharedFlow<SmsEvent> = _events.asSharedFlow()

    /** Counts what is unread now, then follows the socket until cancelled. */
    suspend fun run(context: Context) {
        refresh(context)
        MessagingLive.events(context).collect { event ->
            _events.emit(event)
            refresh(context)
        }
    }

    private var counts: Map<String, Int> = emptyMap()

    /** Recounts the unread conversations across the seat's inboxes; an inbox that fails keeps its last count. */
    suspend fun refresh(context: Context) {
        val current = generation.get()
        lock.withLock {
            if (generation.get() != current) return
            refreshCounts(context.applicationContext, current)
        }
    }

    private suspend fun refreshCounts(app: Context, current: Long) {
        val result = withContext(Dispatchers.IO) {
            try {
                val repository = MessagingRepository.from(app)
                val tracker = UnreadTracker(PrefsUnreadStore(app))
                val inboxes = repository.inboxes()
                val enabled = inboxes.filter { it.enabled }
                val fresh = mutableMapOf<String, Int>()
                enabled.forEach { inbox ->
                    try {
                        fresh[inbox.didId] = tracker.observe(inbox.didId, repository.conversations(inbox.didId)).size
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.d(TAG, "Unread check failed for one inbox: ${e.javaClass.simpleName}")
                    }
                }
                // Read-only numbers still have conversation history.
                inboxes.isNotEmpty() to UnreadCounts.merge(counts, enabled.map { it.didId }, fresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Top-level inbox availability only. A single failed number
                // above never disables the others.
                if (e is PbxApiClient.HttpException && (e.code == 403 || e.code == 404)) {
                    false to emptyMap()
                } else {
                    Log.d(TAG, "Unread check failed: ${e.javaClass.simpleName}")
                    null
                }
            }
        } ?: return
        if (generation.get() != current) return
        _hasInbox.value = result.first
        counts = result.second
        _unread.value = counts.values.sum()
    }

    fun clear(context: Context) {
        generation.incrementAndGet()
        _hasInbox.value = null
        _unread.value = 0
        counts = emptyMap()
        context.getSharedPreferences("aria_messages", Context.MODE_PRIVATE).edit().clear().apply()
    }
}
