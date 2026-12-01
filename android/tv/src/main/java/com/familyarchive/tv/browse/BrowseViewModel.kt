package com.familyarchive.tv.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FolderDto
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class BrowseViewModel(api: ArchiveApi, root: suspend () -> Crumb) : ViewModel() {
    private val browser = Browser(api, root)
    val state: StateFlow<BrowserState> = browser.state
    private var navigation: Job? = null

    init {
        navigate { browser.reload() }
    }

    fun open(folder: FolderDto) = navigate { browser.open(folder) }

    /** False at the root, so the caller lets Back leave the app. */
    fun up(): Boolean {
        if (state.value.path.size <= 1) return false
        navigate { browser.up() }
        return true
    }

    fun retry() = navigate { browser.reload() }

    fun onTileFocused(index: Int) {
        viewModelScope.launch { browser.onTileFocused(index) }
    }

    fun focus(key: String) = browser.focus(key)

    /** A new navigation cancels the previous one (fast OK/Back presses). */
    private fun navigate(block: suspend () -> Unit) {
        navigation?.cancel()
        navigation = viewModelScope.launch { block() }
    }
}
