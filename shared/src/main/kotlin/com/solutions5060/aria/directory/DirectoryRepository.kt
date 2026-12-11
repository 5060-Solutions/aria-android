package com.solutions5060.aria.directory

import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.service.PbxApiClient.Conditional
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the directory and its photos are kept between launches (encrypted on a device). */
interface DirectoryStore {
    fun loadDirectory(): String?
    fun saveDirectory(json: String)
    fun loadPhoto(key: String): CachedPhoto?
    fun savePhoto(key: String, photo: CachedPhoto)
    fun removePhoto(key: String)
    fun clear()
}

/** A photo's bytes, the directory hash it was fetched for ([source]) and the ETag the PBX served it with. */
class CachedPhoto(val source: String, val etag: String?, val bytes: ByteArray)

/**
 * What the app knows of the directory. [available] is false until the PBX has served one, and stays
 * false on a PBX without the route (404 or 405): then nothing of the directory is shown, quietly.
 */
data class DirectoryState(
    val available: Boolean = false,
    val snapshot: DirectorySnapshot = DirectorySnapshot(null, emptyList()),
) {
    val people: List<DirectoryEntry> get() = snapshot.people
}

/** How a refresh ended. */
enum class DirectoryRefresh { UPDATED, UNCHANGED, UNSUPPORTED }

/**
 * The company directory: kept in memory and in [store], refreshed with `If-None-Match` so an unchanged
 * directory costs a 304. Photos are cached the same way per size, keyed by the directory's photo hash, so
 * a changed photo is fetched again and an unchanged one never is. Every method that touches the network
 * blocks; call them off the main thread. [match] and [cachedPhoto] read memory and disk only.
 */
class DirectoryRepository(
    private val api: () -> PbxApiClient,
    private val auth: PbxAuth,
    private val store: DirectoryStore,
    /** The country national numbers are read in (the dialer's), for matching caller numbers. */
    private val country: () -> String,
) {
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<DirectoryState> = _state.asStateFlow()

    @Volatile
    private var index: Triple<DirectorySnapshot, String, DirectoryIndex>? = null

    private val photos = object : LinkedHashMap<String, CachedPhoto>(MEMORY_PHOTOS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedPhoto>?) = size > MEMORY_PHOTOS
    }

    private val refreshLock = Any()

    /** Set by [clear] (sign-out): an answer still in flight is dropped rather than written back. */
    @Volatile
    private var closed = false

    /** Guards the writes after a request, so none lands once [clear] has run. */
    private val writeLock = Any()

    private fun initialState(): DirectoryState {
        val cached = runCatching { store.loadDirectory()?.let(DirectoryJson::parse) }.getOrNull()
        return if (cached != null) DirectoryState(available = true, snapshot = cached) else DirectoryState()
    }

    /**
     * Fetches the directory unless the PBX says the copy here is current. A PBX without the route
     * ([DirectoryRefresh.UNSUPPORTED]) empties it. Throws on other failures (offline, 5xx), keeping the copy.
     */
    fun refresh(): DirectoryRefresh = synchronized(refreshLock) {
        val held = _state.value.takeIf { it.available }?.snapshot?.version
        val answer = try {
            auth.withAuth { jwt -> api().directory(jwt, held?.let { "\"$it\"" }) }
        } catch (e: PbxApiClient.HttpException) {
            if (e.code == 404 || e.code == 405) {
                synchronized(writeLock) { if (!closed) unsupported() }
                return DirectoryRefresh.UNSUPPORTED
            }
            throw e
        }
        when (answer) {
            Conditional.NotModified -> DirectoryRefresh.UNCHANGED
            is Conditional.Fresh -> {
                val parsed = DirectoryJson.parse(answer.value)
                val snapshot = if (parsed.version == null) parsed.copy(version = answer.etag?.trim('"')) else parsed
                synchronized(writeLock) {
                    if (closed) return DirectoryRefresh.UNCHANGED
                    store.saveDirectory(DirectoryJson.toJson(snapshot))
                    _state.value = DirectoryState(available = true, snapshot = snapshot)
                }
                DirectoryRefresh.UPDATED
            }
        }
    }

    /** Whether a `directory.changed` event for [version] is news here ("" or a version not held). */
    fun isNewVersion(version: String): Boolean =
        version.isEmpty() || !_state.value.available || version != _state.value.snapshot.version

    private fun unsupported() {
        store.clear()
        synchronized(photos) { photos.clear() }
        _state.value = DirectoryState()
    }

    /** The entry [remote] (SIP URI or number) belongs to, or null. Memory only; safe on the main thread. */
    fun match(remote: String): DirectoryEntry? {
        val state = _state.value
        if (!state.available) return null
        val country = country()
        val current = index?.takeIf { it.first === state.snapshot && it.second == country }?.third
            ?: DirectoryIndex(state.people, country).also { index = Triple(state.snapshot, country, it) }
        return current.match(remote)
    }

    /** [entry]'s photo in [size] px if it is cached here and current; never touches the network. */
    fun cachedPhoto(entry: DirectoryEntry, size: Int): ByteArray? {
        val photo = entry.photo ?: return null
        val key = photoKey(entry, size)
        val cached = synchronized(photos) { photos[key] } ?: store.loadPhoto(key)?.also { remember(key, it) }
        return cached?.takeIf { it.source == photo.etag }?.bytes
    }

    /**
     * [entry]'s photo in [size] px (96, 192 or 512): from the cache while its hash is current, else from
     * the PBX (a 304 keeps the cached bytes). Null when the entry has none or the PBX has none (404).
     */
    fun photo(entry: DirectoryEntry, size: Int): ByteArray? {
        val photo = entry.photo ?: return null
        cachedPhoto(entry, size)?.let { return it }
        val key = photoKey(entry, size)
        val stale = synchronized(photos) { photos[key] } ?: store.loadPhoto(key)
        val answer = try {
            auth.withAuth { jwt -> api().directoryPhoto(jwt, photo.url, size, stale?.etag) }
        } catch (e: PbxApiClient.HttpException) {
            if (e.code == 404 || e.code == 405) {
                synchronized(photos) { photos.remove(key) }
                store.removePhoto(key)
                return null
            }
            throw e
        } ?: return null
        val fresh = when (answer) {
            Conditional.NotModified -> stale?.let { CachedPhoto(photo.etag, it.etag, it.bytes) } ?: return null
            is Conditional.Fresh -> CachedPhoto(photo.etag, answer.etag, answer.value)
        }
        if (fresh.bytes.isEmpty()) return null
        synchronized(writeLock) {
            if (closed) return null
            store.savePhoto(key, fresh)
            remember(key, fresh)
        }
        return fresh.bytes
    }

    private fun remember(key: String, photo: CachedPhoto) {
        synchronized(photos) { photos[key] = photo }
    }

    /**
     * Sets the user's own photo (`PUT /api/v1/me/photo`, at most 5 MB of JPEG, PNG or WebP), then
     * refreshes the directory so the new photo's hash is known. Throws [PbxApiClient.HttpException]
     * (413 too large, 422 not an image, 404/405 a PBX without the route).
     */
    fun setMyPhoto(bytes: ByteArray, contentType: String) {
        auth.withAuth { jwt -> api().putMyPhoto(jwt, bytes, contentType) }
        runCatching { refresh() }
    }

    /** Removes the user's own photo (`DELETE /api/v1/me/photo`), then refreshes the directory. */
    fun removeMyPhoto() {
        auth.withAuth { jwt -> api().deleteMyPhoto(jwt) }
        runCatching { refresh() }
    }

    /** Forgets the directory and every photo (sign-out). */
    fun clear() {
        synchronized(writeLock) {
            closed = true
            unsupported()
        }
    }

    companion object {
        /** Photo sizes the PBX serves. */
        const val SMALL = 96
        const val MEDIUM = 192
        const val LARGE = 512

        private const val MEMORY_PHOTOS = 64

        private fun photoKey(entry: DirectoryEntry, size: Int) = "${entry.extensionId}_$size"
    }
}
