package com.familyarchive.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.auth.Session
import com.familyarchive.tv.browse.BrowseScreen
import com.familyarchive.tv.browse.BrowseViewModel
import com.familyarchive.tv.browse.isMedia
import com.familyarchive.tv.browse.isPdf
import com.familyarchive.tv.browse.isVideo
import com.familyarchive.tv.browse.mediaKey
import com.familyarchive.tv.frame.PhotoFrameScreen
import com.familyarchive.tv.pairing.PairingScreen
import com.familyarchive.tv.pairing.PairingViewModel
import com.familyarchive.tv.player.PlayerScreen
import com.familyarchive.tv.recent.RecentScreen
import com.familyarchive.tv.recent.RecentViewModel
import com.familyarchive.tv.slideshow.SlideshowScreen
import com.familyarchive.tv.viewer.PdfViewerScreen
import com.familyarchive.tv.viewer.PhotoViewerScreen
import com.familyarchive.tv.viewer.StreamUrls

/** Pairing while signed out, the archive while signed in; a 401 anywhere flips back to pairing. */
@Composable
fun TvRoot(graph: TvGraph) {
    val auth by graph.sessions.state.collectAsStateWithLifecycle()
    when (val a = auth) {
        is AuthState.SignedOut -> {
            val vm = viewModel(key = "pairing-${a.id}") { PairingViewModel(graph.pairingFlow()::run, graph.sessions::onPaired) }
            PairingScreen(vm)
        }
        is AuthState.SignedIn -> SignedIn(graph, a.session)
    }
}

@Composable
private fun SignedIn(graph: TvGraph, session: Session) {
    // The grids' ViewModels outlive the full-screen screens, so Back returns to the same listing.
    val browse = viewModel(key = "browse-${session.id}") { BrowseViewModel(session.api) { session.profiles.refresh().rootCrumb } }
    val profile by session.profiles.current.collectAsStateWithLifecycle()
    val recent = viewModel(key = "recent-${session.id}") { RecentViewModel(session.api) }
    val streamUrls = remember(session.id) { StreamUrls(session.api) }
    var nav by remember(session.id) { mutableStateOf(NavStack()) }

    /** Back from a full-screen screen; returning to the grid focuses the tile of [last]. */
    fun close(last: FileDto?) {
        if (nav.screens.size == 2 && last != null) {
            if (nav.section == Section.Folders) browse.focus(mediaKey(last.id)) else recent.focus(mediaKey(last.id))
        }
        nav = nav.close(last)
    }

    fun openMedia(items: List<FileDto>, file: FileDto) {
        nav = if (file.isVideo()) nav.open(Screen.Player(file))
        else if (file.isPdf()) nav.open(Screen.Pdf(file))
        else {
            val photos = items.filter { it.isMedia() } // PDFs open on their own screen
            nav.open(Screen.Viewer(photos, photos.indexOf(file).coerceAtLeast(0)))
        }
    }

    when (val top = nav.top) {
        is Screen.Grid -> Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp)) {
            TopNav(
                current = top.section,
                onSection = { section ->
                    if (section != nav.section) {
                        nav = nav.show(section)
                        if (section == Section.Recent) recent.open()
                    }
                },
                onPhotoFrame = { nav = nav.open(Screen.PhotoFrame) },
                guest = profile?.isGuest == true,
            )
            Spacer(Modifier.height(16.dp))
            when (top.section) {
                Section.Folders -> BrowseScreen(
                    browse,
                    session.baseUrl,
                    session.api,
                    onOpenMedia = { openMedia(browse.state.value.media, it) },
                    onSlideshow = { media -> nav = nav.open(Screen.Slideshow(media, 0)) },
                    guest = profile?.isGuest == true,
                )
                Section.Recent -> {
                    BackHandler { nav = nav.show(Section.Folders) }
                    RecentScreen(recent, session.baseUrl, session.api, onOpenMedia = { openMedia(recent.state.value.media, it) })
                }
            }
        }
        // Before covering the viewer, remember where it is, so Back from the player / slideshow lands there.
        is Screen.Viewer -> PhotoViewerScreen(
            streamUrls,
            session.baseUrl,
            top.items,
            top.index,
            onPlay = { i -> nav = nav.close().open(top.copy(index = i)).open(Screen.Player(top.items[i])) },
            onSlideshow = { i -> nav = nav.close().open(top.copy(index = i)).open(Screen.Slideshow(top.items, i)) },
            onClose = { close(it) },
        )
        is Screen.Player -> PlayerScreen(graph, top.file, streamUrls, onClose = { close(top.file) })
        is Screen.Pdf -> PdfViewerScreen(session.api, session.baseUrl, top.file, onClose = { close(top.file) })
        is Screen.Slideshow -> SlideshowScreen(top.items, top.start, streamUrls, onClose = { close(it) })
        Screen.PhotoFrame -> {
            BackHandler { close(null) }
            PhotoFrameScreen(session.api, streamUrls)
        }
    }
}
