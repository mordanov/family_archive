@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.ui.ErrorPanel

@Composable
fun BrowseScreen(vm: BrowseViewModel, baseUrl: String, onOpenMedia: (FileDto) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    // At the root Back is not handled, so the activity finishes (leaves the app).
    BackHandler(enabled = state.path.size > 1) { vm.up() }
    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp)) {
        Text(
            state.path.joinToString(" › ") { it.name },
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(16.dp))
        val error = state.error
        when {
            error != null -> ErrorPanel(error, onRetry = vm::retry, modifier = Modifier.fillMaxSize())
            state.tileCount == 0 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (state.loading) "Loading…" else "No photos or videos here", style = MaterialTheme.typography.titleLarge)
            }
            else -> TileGrid(
                state,
                baseUrl,
                onTileFocused = vm::onTileFocused,
                onOpenFolder = vm::open,
                onOpenMedia = { file ->
                    vm.focus(mediaKey(file.id))
                    onOpenMedia(file)
                },
            )
        }
    }
}
