package com.familyarchive.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.auth.Session
import com.familyarchive.tv.browse.BrowseScreen
import com.familyarchive.tv.browse.BrowseViewModel
import com.familyarchive.tv.browse.mediaKey
import com.familyarchive.tv.pairing.PairingScreen
import com.familyarchive.tv.pairing.PairingViewModel
import com.familyarchive.tv.viewer.PhotoViewerScreen

/** Pairing while signed out, the archive while signed in; a 401 anywhere flips back to pairing. */
@Composable
fun TvRoot(graph: TvGraph) {
    val auth by graph.sessions.state.collectAsStateWithLifecycle()
    when (val a = auth) {
        is AuthState.SignedOut -> {
            val vm = viewModel(key = "pairing-${a.id}") { PairingViewModel(graph.pairingFlow()::run, graph.sessions::onPaired) }
            PairingScreen(vm)
        }
        is AuthState.SignedIn -> SignedIn(a.session)
    }
}

/** The viewer's snapshot of the folder's media at the moment a tile was opened. */
private data class ViewerArgs(val items: List<FileDto>, val index: Int)

@Composable
private fun SignedIn(session: Session) {
    // The grid's ViewModel outlives the viewer, so Back returns to the same listing.
    val browse = viewModel(key = "browse-${session.id}") { BrowseViewModel(session.api) }
    var viewer by remember(session.id) { mutableStateOf<ViewerArgs?>(null) }
    val open = viewer
    if (open == null) {
        BrowseScreen(browse, session.baseUrl, onOpenMedia = { file ->
            val media = browse.state.value.media
            viewer = ViewerArgs(media, media.indexOf(file).coerceAtLeast(0))
        })
    } else {
        PhotoViewerScreen(session.api, session.baseUrl, open.items, open.index, onClose = { last ->
            browse.focus(mediaKey(last.id))
            viewer = null
        })
    }
}
