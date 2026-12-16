package com.familyarchive.tv.browse

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FolderDto
import com.familyarchive.core.api.FolderListingDto
import com.familyarchive.tv.net.requestError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Load the next page when a tile this close to the end gets focus. */
const val PREFETCH_DISTANCE = 10

/**
 * Folder navigation for the TV grid. Call from one coroutine context (the ViewModel's main scope).
 * [root] resolves the token's root folder (family: the archive root, guest: its own subtree).
 */
class Browser(private val api: ArchiveApi, private val root: suspend () -> Crumb) {
    private val _state = MutableStateFlow(BrowserState())
    val state: StateFlow<BrowserState> = _state.asStateFlow()

    /** (Re)loads the current folder's first page, keeping the focus target; first resolves the root. */
    suspend fun reload() {
        val s = _state.value
        if (s.path.isEmpty()) start() else load(s.path, s.focusKey)
    }

    private suspend fun start() {
        _state.value = BrowserState(loading = true)
        val rootCrumb = try {
            root()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateIfStill(emptyList()) { it.copy(loading = false, error = requestError(e)) }
            return
        }
        load(listOf(rootCrumb), focusKey = null)
    }

    suspend fun open(folder: FolderDto) = load(_state.value.path + Crumb(folder.id, folder.name), focusKey = null)

    /** Goes to the parent folder and focuses the folder we came from; false at the root. */
    suspend fun up(): Boolean {
        val path = _state.value.path
        if (path.size <= 1) return false
        load(path.dropLast(1), focusKey = folderKey(path.last().id))
        return true
    }

    /** Appends the next page once focus is within [PREFETCH_DISTANCE] tiles of the end. */
    suspend fun onTileFocused(index: Int) {
        val s = _state.value
        val cursor = s.nextCursor ?: return
        if (s.loading || index < s.tileCount - PREFETCH_DISTANCE) return
        _state.value = s.copy(loading = true)
        try {
            val page = api.listChildren(s.current.id, cursor)
            updateIfStill(s.path) {
                it.copy(
                    folders = it.folders + page.folders,
                    media = it.media + page.mediaOnly(),
                    nextCursor = page.nextCursor,
                    loading = false,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keep what is shown; the cursor stays, so focusing near the end again retries.
            updateIfStill(s.path) { it.copy(loading = false) }
        }
    }

    /** Remembers which tile to focus when the grid is shown again (e.g. after the viewer). */
    fun focus(key: String) {
        _state.update { it.copy(focusKey = key) }
    }

    private suspend fun load(path: List<Crumb>, focusKey: String?) {
        _state.value = BrowserState(path = path, loading = true, focusKey = focusKey)
        try {
            val page = api.listChildren(path.last().id)
            updateIfStill(path) {
                it.copy(folders = page.folders, media = page.mediaOnly(), nextCursor = page.nextCursor, loading = false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateIfStill(path) { it.copy(loading = false, error = requestError(e)) }
        }
    }

    /** Drops results that arrive after the user already navigated elsewhere. */
    private inline fun updateIfStill(path: List<Crumb>, crossinline change: (BrowserState) -> BrowserState) {
        _state.update { if (it.path == path) change(it) else it }
    }

    private fun FolderListingDto.mediaOnly() = files.filter { it.isMedia() || it.isPdf() }
}
