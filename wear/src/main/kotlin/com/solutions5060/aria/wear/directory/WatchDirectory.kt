package com.solutions5060.aria.wear.directory

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.solutions5060.aria.directory.DirectoryEntry
import com.solutions5060.aria.directory.DirectoryRepository
import com.solutions5060.aria.directory.DirectoryState
import com.solutions5060.aria.directory.EncryptedDirectoryStore
import com.solutions5060.aria.pbx.DialCountry
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.WatchScope
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The company directory on the watch, fetched with the watch's own session (it calls the PBX directly):
 * caller names and 96 px photos for the ring, recents and the Company list. Kept encrypted on the watch
 * apart from the phone's copy and refreshed whenever the app comes to the foreground.
 */
object WatchDirectory {

    private const val TAG = "WatchDirectory"
    const val PHOTO_SIZE = DirectoryRepository.SMALL

    private val _state = MutableStateFlow(DirectoryState())
    val state: StateFlow<DirectoryState> = _state.asStateFlow()

    @Volatile
    private var current: Pair<String, DirectoryRepository>? = null
    private var mirror: Job? = null

    fun repository(context: Context): DirectoryRepository? {
        val app = context.applicationContext
        val url = runCatching { WatchAccountStore(app).account()?.apiUrl }.getOrNull() ?: return null
        // Per account: another extension (even on the same PBX) starts from an empty directory.
        val key = "$url|" + (runCatching { WatchAccountStore(app).extensionId() }.getOrNull()).orEmpty()
        current?.takeIf { it.first == key }?.let { return it.second }
        return synchronized(this) {
            current?.takeIf { it.first == key }?.let { return it.second }
            // The account changed under a running app: the last one's copy goes before the new one reads the disk.
            current?.second?.clear()
            DirectoryRepository(
                api = PbxApiClient(url).let { client -> { client } },
                auth = WatchApi.auth(app),
                store = EncryptedDirectoryStore(app, "watch_directory"),
                country = { DialCountry.state.value },
            ).also { repo ->
                current = key to repo
                _state.value = repo.state.value
                mirror?.cancel()
                mirror = WatchScope.scope.launch { repo.state.collect { _state.value = it } }
            }
        }
    }

    /** The entry [remote] belongs to; reads memory and the copy on the watch only. */
    fun match(context: Context, remote: String): DirectoryEntry? = try {
        repository(context)?.match(remote)
    } catch (e: Exception) {
        null
    }

    /** One refresh; offline keeps the copy on the watch. */
    suspend fun refresh(context: Context) {
        withContext(Dispatchers.IO) {
            try {
                repository(context)?.refresh()
            } catch (e: Exception) {
                Log.d(TAG, "Refresh failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** The 96 px photo if it is on the watch already; never touches the network. */
    fun cachedBitmap(context: Context, entry: DirectoryEntry): Bitmap? = try {
        repository(context)?.cachedPhoto(entry, PHOTO_SIZE)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    } catch (e: Exception) {
        null
    }

    /** The 96 px photo, fetched when not on the watch. Blocks. */
    fun bitmap(context: Context, entry: DirectoryEntry): Bitmap? = try {
        repository(context)?.photo(entry, PHOTO_SIZE)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    } catch (e: Exception) {
        Log.d(TAG, "Photo failed: ${e.javaClass.simpleName}")
        null
    }

    /** Forgets the directory and its photos (sign-out). */
    fun clear(context: Context) {
        synchronized(this) {
            mirror?.cancel()
            mirror = null
            current?.second?.clear() ?: EncryptedDirectoryStore(context.applicationContext, "watch_directory").clear()
            current = null
            _state.value = DirectoryState()
        }
    }
}
