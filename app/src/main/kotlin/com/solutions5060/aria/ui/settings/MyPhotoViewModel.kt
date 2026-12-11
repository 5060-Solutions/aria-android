package com.solutions5060.aria.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.solutions5060.aria.directory.DirectoryRepository
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Setting and removing the user's own directory photo. Both block; the view model runs them off the main thread. */
interface MyPhotoActions {
    fun upload(bytes: ByteArray, contentType: String)
    fun remove()
}

/** [MyPhotoActions] through the directory, which refreshes itself afterwards so the new photo shows. */
class RepositoryPhotoActions(private val repository: () -> DirectoryRepository?) : MyPhotoActions {
    override fun upload(bytes: ByteArray, contentType: String) =
        (repository() ?: throw IllegalStateException("Not signed in")).setMyPhoto(bytes, contentType)

    override fun remove() = (repository() ?: throw IllegalStateException("Not signed in")).removeMyPhoto()
}

/** A photo ready to send: resized on the device to well under the PBX's 5 MB. */
class PreparedPhoto(val bytes: ByteArray, val contentType: String)

enum class PhotoError {
    /** The picked file could not be read as an image. */
    UNREADABLE,

    /** 413: still too large for the PBX. */
    TOO_LARGE,

    /** 422: the PBX did not take it as an image. */
    NOT_AN_IMAGE,

    /** Offline, or any other refusal. */
    FAILED,
}

data class MyPhotoUiState(
    val busy: Boolean = false,
    val error: PhotoError? = null,
    /** The PBX has no photo route (404/405): the row hides itself. */
    val unsupported: Boolean = false,
)

/** Settings > Account > Your photo. */
class MyPhotoViewModel(
    private val actions: MyPhotoActions,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow(MyPhotoUiState())
    val state: StateFlow<MyPhotoUiState> = _state.asStateFlow()

    /** Reads and resizes the picked photo with [prepare] (null: not an image), then sends it. */
    fun set(prepare: () -> PreparedPhoto?) = run {
        val photo = prepare() ?: throw Unreadable()
        actions.upload(photo.bytes, photo.contentType)
    }

    fun remove() = run { actions.remove() }

    fun dismissError() {
        _state.value = _state.value.copy(error = null)
    }

    private fun run(block: () -> Unit) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true, error = null)
        viewModelScope.launch {
            val failure = withContext(io) { runCatching(block).exceptionOrNull() }
            _state.value = when {
                failure == null -> MyPhotoUiState()
                failure is PbxApiClient.HttpException && (failure.code == 404 || failure.code == 405) ->
                    MyPhotoUiState(unsupported = true)
                else -> MyPhotoUiState(error = errorOf(failure))
            }
        }
    }

    private class Unreadable : Exception()

    private fun errorOf(e: Throwable): PhotoError = when {
        e is Unreadable -> PhotoError.UNREADABLE
        e is PbxApiClient.HttpException && e.code == 413 -> PhotoError.TOO_LARGE
        e is PbxApiClient.HttpException && e.code == 422 -> PhotoError.NOT_AN_IMAGE
        else -> PhotoError.FAILED
    }
}
