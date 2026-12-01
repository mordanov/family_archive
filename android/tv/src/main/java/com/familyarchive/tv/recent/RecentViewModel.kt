package com.familyarchive.tv.recent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.tv.browse.BrowserState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Loads only when the Recent tab is opened, so the Folders start screen costs one request. */
class RecentViewModel(api: ArchiveApi) : ViewModel() {
    private val feed = RecentFeed(api)
    val state: StateFlow<BrowserState> = feed.state
    private var loading: Job? = null

    /** The Recent tab was selected: newest first, focus on the first tile. */
    fun open() = load { feed.reload(focusKey = null) }

    fun retry() = load { feed.reload() }

    fun onTileFocused(index: Int) {
        viewModelScope.launch { feed.onTileFocused(index) }
    }

    fun focus(key: String) = feed.focus(key)

    private fun load(block: suspend () -> Unit) {
        loading?.cancel()
        loading = viewModelScope.launch { block() }
    }
}
