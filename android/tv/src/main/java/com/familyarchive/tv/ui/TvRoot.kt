package com.familyarchive.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.auth.Session
import com.familyarchive.tv.browse.BrowseScreen
import com.familyarchive.tv.browse.BrowseViewModel
import com.familyarchive.tv.pairing.PairingScreen
import com.familyarchive.tv.pairing.PairingViewModel

/** Pairing while signed out, the archive while signed in; a 401 anywhere flips back to pairing. */
@Composable
fun TvRoot(graph: TvGraph) {
    val auth by graph.sessions.state.collectAsStateWithLifecycle()
    when (val a = auth) {
        is AuthState.SignedOut -> {
            val vm = viewModel(key = "pairing-${a.id}") { PairingViewModel(graph.pairingFlow(), graph.sessions::onPaired) }
            PairingScreen(vm)
        }
        is AuthState.SignedIn -> SignedIn(a.session)
    }
}

@Composable
private fun SignedIn(session: Session) {
    val browse = viewModel(key = "browse-${session.id}") { BrowseViewModel(session.api) }
    BrowseScreen(browse, session.baseUrl, onOpenMedia = {})
}
