package com.solutions5060.aria.updates

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex

/** app-versions.json; null on any failure (offline, HTTP error, bad JSON). */
fun interface UpdateConfigSource {
    suspend fun fetch(): AppVersionConfig?
}

/** Google Play's view of this install. Every call answers null/false when Play cannot be asked (sideloaded builds). */
interface PlayUpdateSource {
    /** The versionCode Play offers, or null when none is available. */
    suspend fun availableVersionCode(): Int?

    /** A flexible update has downloaded and waits for [completeUpdate]. */
    suspend fun isDownloaded(): Boolean
}

/** Persists what the checks found, so the prompts survive a restart within the day. */
interface UpdateStore {
    fun load(): UpdateState
    fun save(state: UpdateState)
    var lastCheckMs: Long?
}

/**
 * Runs the checks behind the update prompts. [onForeground] reads
 * app-versions.json and asks Play at most once a day ([UpdatePolicy.isDue]);
 * the "downloaded" status is local and is read every time.
 */
class UpdateChecker(
    private val config: UpdateConfigSource,
    private val play: PlayUpdateSource,
    private val store: UpdateStore,
    private val installedVersionCode: Int,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(store.load().copy(downloaded = false))
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val running = Mutex()

    suspend fun onForeground() {
        // A second foreground while a check runs does not start another.
        if (!running.tryLock()) return
        try {
            if (play.isDownloaded()) _state.update { it.copy(downloaded = true) }
            val now = clock()
            // Blocked by "Update required", every foreground checks again, so a
            // lowered minimum lets people back in at once.
            if (!UpdatePolicy.isRequired(installedVersionCode, _state.value) &&
                !UpdatePolicy.isDue(store.lastCheckMs, now)
            ) {
                return
            }
            val fetched = config.fetch()
            val available = play.availableVersionCode()
            _state.update { s ->
                // A failed fetch keeps the last minimum read; with none, there is no prompt.
                val withConfig = fetched?.let { s.copy(minimumVersionCode = it.minimumVersionCode, message = it.message) } ?: s
                withConfig.copy(availableVersionCode = available)
            }
            store.save(_state.value)
            // Only a successful read counts as today's check; a failure tries again at the next foreground.
            if (fetched != null) store.lastCheckMs = now
        } finally {
            running.unlock()
        }
    }

    /** "Not now" on the banner: hidden until Play offers a newer version than this one. */
    fun dismissBanner() {
        _state.update { it.copy(dismissedVersionCode = it.availableVersionCode) }
        store.save(_state.value)
    }

    fun onDownloaded() {
        _state.update { it.copy(downloaded = true) }
    }

    /** The download failed or was canceled: no restart to offer. */
    fun onDownloadEnded() {
        _state.update { it.copy(downloaded = false) }
    }
}
