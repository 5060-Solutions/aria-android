package com.solutions5060.aria.directory

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.messaging.EventSocket
import com.solutions5060.aria.pbx.DialCountry
import com.solutions5060.aria.pbx.StoredPbxAuth
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The company directory of the signed-in account: caller ID names and photos for calls, history and
 * messages, and the Company tab of Contacts. Read from the encrypted copy on the device at once, then
 * refreshed whenever the app comes to the foreground and on every `directory.changed` event of the
 * app's one event socket while it is there ([run]). A PBX without the directory shows none of it.
 */
object CompanyDirectory {

    private const val TAG = "CompanyDirectory"

    private val _state = MutableStateFlow(DirectoryState())

    /** The directory of the current account; empty and unavailable when signed out or unsupported. */
    val state: StateFlow<DirectoryState> = _state.asStateFlow()

    @Volatile
    private var current: Pair<String, DirectoryRepository>? = null
    private var mirror: Job? = null

    /** The repository for the saved account, or null when no PBX is configured. */
    fun repository(context: Context): DirectoryRepository? {
        val app = context.applicationContext
        val auth = StoredPbxAuth(app)
        val url = runCatching { auth.apiUrl() }.getOrNull() ?: return null
        // Per account: another extension (even on the same PBX) starts from an empty directory.
        val key = "$url|" + (app.getSharedPreferences(com.solutions5060.aria.service.EngineManager.PREFS_NAME, Context.MODE_PRIVATE).getString("extension_id", null)).orEmpty()
        current?.takeIf { it.first == key }?.let { return it.second }
        return synchronized(this) {
            current?.takeIf { it.first == key }?.let { return it.second }
            // The account changed under a running app: the last one's copy goes before the new one reads the disk.
            current?.second?.clear()
            DirectoryRepository(
                api = PbxApiClient(url).let { client -> { client } },
                auth = auth,
                store = EncryptedDirectoryStore(app),
                country = { DialCountry.state.value },
            ).also { repo ->
                current = key to repo
                _state.value = repo.state.value
                mirror?.cancel()
                mirror = AppScope.scope.launch { repo.state.collect { _state.value = it } }
            }
        }
    }

    /** The directory entry [remote] belongs to; memory and disk only, safe on the main thread. */
    fun match(context: Context, remote: String): DirectoryEntry? = try {
        repository(context)?.match(remote)
    } catch (e: Exception) {
        Log.w(TAG, "Match failed: ${e.javaClass.simpleName}")
        null
    }

    /**
     * Refreshes now, then on every change event and every time the event socket reconnects (a change
     * sent while it was down is lost), until canceled (collected while the app is started).
     */
    suspend fun run(context: Context) {
        val app = context.applicationContext
        follow(
            texts = EventSocket.texts(app),
            reconnects = EventSocket.reconnects,
            isNewVersion = { repository(app)?.isNewVersion(it) == true },
            refresh = { refresh(app) },
        )
    }

    /** [run]'s loop, apart from Android: refresh, then on each new version in [texts] and each of [reconnects]. */
    internal suspend fun follow(
        texts: Flow<String>,
        reconnects: Flow<Unit>,
        isNewVersion: (String) -> Boolean,
        refresh: suspend () -> Unit,
    ) = coroutineScope {
        // Subscribed before the first refresh, so a reconnect during it is not missed.
        launch(start = CoroutineStart.UNDISPATCHED) { reconnects.collect { refresh() } }
        refresh()
        texts.mapNotNull { DirectoryJson.changedEvent(it) }.collect { version ->
            if (isNewVersion(version)) refresh()
        }
    }

    /** One refresh; failures (offline) keep the copy on the device and are only logged. */
    suspend fun refresh(context: Context) {
        withContext(Dispatchers.IO) {
            try {
                repository(context)?.refresh()
            } catch (e: Exception) {
                Log.d(TAG, "Refresh failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** [entry]'s photo in [size] px if it is already on the device, decoded; never touches the network. */
    fun cachedBitmap(context: Context, entry: DirectoryEntry, size: Int): Bitmap? = try {
        repository(context)?.cachedPhoto(entry, size)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    } catch (e: Exception) {
        null
    }

    /** [entry]'s photo in [size] px, fetched when it is not on the device. Blocks; call it off the main thread. */
    fun bitmap(context: Context, entry: DirectoryEntry, size: Int): Bitmap? = try {
        repository(context)?.photo(entry, size)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    } catch (e: Exception) {
        Log.d(TAG, "Photo failed: ${e.javaClass.simpleName}")
        null
    }

    /** Fetches [entry]'s photo in the background, so the next [cachedBitmap] has it. */
    fun prefetch(context: Context, entry: DirectoryEntry, size: Int) {
        if (entry.photo == null) return
        val app = context.applicationContext
        AppScope.scope.launch { bitmap(app, entry, size) }
    }

    /** Forgets the directory and its photos (sign-out). */
    fun clear(context: Context) {
        synchronized(this) {
            mirror?.cancel()
            mirror = null
            current?.second?.clear() ?: EncryptedDirectoryStore(context.applicationContext).clear()
            current = null
            _state.value = DirectoryState()
        }
    }
}
