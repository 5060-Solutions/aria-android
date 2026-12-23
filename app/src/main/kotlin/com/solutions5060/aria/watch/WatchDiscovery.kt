package com.solutions5060.aria.watch

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One lookup from the phone. A connected node alone cannot establish whether Aria is installed. */
internal data class WatchSnapshot(
    val watches: List<WatchNode> = emptyList(),
    val connected: List<WatchNode> = emptyList(),
    val unavailable: Boolean = false,
    val checking: Boolean = false,
)

internal class WatchDiscovery {
    private val current = MutableStateFlow(WatchSnapshot())
    val snapshot = current.asStateFlow()
    private var revision = 0L

    /** Resuming Settings and a capability change can arrive together. Only the last lookup wins. */
    suspend fun refresh(
        installed: suspend () -> List<WatchNode>,
        connected: suspend () -> List<WatchNode>,
    ): WatchSnapshot? {
        val check = synchronized(this) {
            current.value = current.value.copy(checking = true)
            ++revision
        }
        try {
            val result = coroutineScope {
                val nodes = async { query(connected) }
                val withAria = query(installed)
                val all = nodes.await()
                when {
                    withAria == null -> WatchSnapshot(unavailable = true)
                    all == null && withAria.isEmpty() -> WatchSnapshot(unavailable = true)
                    else -> WatchSnapshot(withAria, (all.orEmpty() + withAria).distinctBy { it.id })
                }
            }
            return synchronized(this) {
                if (revision == check) result.also { current.value = it } else null
            }
        } finally {
            synchronized(this) {
                if (revision == check && current.value.checking) current.value = current.value.copy(checking = false)
            }
        }
    }

    private suspend fun query(block: suspend () -> List<WatchNode>): List<WatchNode>? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
