package com.familyarchive.tv.recent

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.tv.browse.BrowserState
import com.familyarchive.tv.browse.Crumb
import com.familyarchive.tv.browse.PREFETCH_DISTANCE
import com.familyarchive.tv.browse.isMedia
import com.familyarchive.tv.net.requestError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The single breadcrumb of the Recent grid. */
val RECENT = Crumb(0, "Recent")

/**
 * Newest images and videos across all folders (`/media/recent`), as a [BrowserState] without folders
 * so the folder grid can show it. Call from one coroutine context (the ViewModel's main scope).
 */
class RecentFeed(private val api: ArchiveApi) {
    private val _state = MutableStateFlow(BrowserState(path = listOf(RECENT)))
    val state: StateFlow<BrowserState> = _state.asStateFlow()

    /** Loads the first page; [focusKey] = the tile to focus afterwards (null = first). */
    suspend fun reload(focusKey: String? = _state.value.focusKey) {
        _state.value = BrowserState(path = listOf(RECENT), loading = true, focusKey = focusKey)
        try {
            val page = api.recentMedia()
            _state.update {
                it.copy(media = page.files.filter { f -> f.isMedia() }, nextCursor = page.nextCursor, loading = false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = requestError(e)) }
        }
    }

    /** Appends the next page once focus is within [PREFETCH_DISTANCE] tiles of the end. */
    suspend fun onTileFocused(index: Int) {
        val s = _state.value
        val cursor = s.nextCursor ?: return
        if (s.loading || index < s.tileCount - PREFETCH_DISTANCE) return
        _state.value = s.copy(loading = true)
        try {
            val page = api.recentMedia(cursor = cursor)
            _state.update {
                if (it.nextCursor != cursor) it
                else it.copy(media = it.media + page.files.filter { f -> f.isMedia() }, nextCursor = page.nextCursor, loading = false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { if (it.nextCursor == cursor) it.copy(loading = false) else it }
        }
    }

    fun focus(key: String) {
        _state.update { it.copy(focusKey = key) }
    }
}
