@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.auth.AuthState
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
        is AuthState.SignedIn -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Connected to ${a.session.baseUrl}")
        }
    }
}
