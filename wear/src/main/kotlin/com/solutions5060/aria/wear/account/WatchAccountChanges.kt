package com.solutions5060.aria.wear.account

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Pair, unpair, token updates and sign-out must not write credentials across account changes. */
internal object WatchAccountChanges {
    private val changes = Mutex()

    suspend fun <T> serialized(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        changes.withLock { block() }
    }
}
