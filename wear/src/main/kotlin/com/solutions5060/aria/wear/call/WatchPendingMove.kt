package com.solutions5060.aria.wear.call

import com.solutions5060.aria.move.PendingMove
import java.util.concurrent.atomic.AtomicReference

/**
 * The move the watch asked for ("Move here" or the phone's "Move to watch") and is waiting to
 * receive, and moves of its own that already failed. In memory only: a move lives seconds.
 */
object WatchPendingMove {
    /** How long a failed move id keeps being refused rather than rung. */
    const val FAILED_KEEP_MS = 60_000L

    private val pending = AtomicReference<PendingMove?>(null)
    private val failed = LinkedHashMap<String, Long>()

    fun set(move: PendingMove) = pending.set(move)

    fun get(): PendingMove? = pending.get()

    /** The move has arrived: it is no longer pending. */
    fun claim(moveId: String) {
        pending.get()?.takeIf { it.moveId.equals(moveId, ignoreCase = true) }?.let { pending.compareAndSet(it, null) }
    }

    fun markFailed(moveId: String, nowMillis: Long = System.currentTimeMillis()) {
        claim(moveId)
        synchronized(failed) { failed[moveId.lowercase()] = nowMillis }
    }

    fun recentlyFailed(moveId: String?, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (moveId.isNullOrEmpty()) return false
        synchronized(failed) {
            failed.entries.removeAll { nowMillis - it.value > FAILED_KEEP_MS }
            return failed.containsKey(moveId.lowercase())
        }
    }

    /** For tests and sign-out. */
    fun clear() {
        pending.set(null)
        synchronized(failed) { failed.clear() }
    }
}
