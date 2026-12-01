@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.ui.ErrorPanel
import com.familyarchive.tv.viewer.CenteredMessage

/** The Folders grid. [onSlideshow] gets the folder's loaded media (shown only when it has images). */
@Composable
fun BrowseScreen(
    vm: BrowseViewModel,
    baseUrl: String,
    onOpenMedia: (FileDto) -> Unit,
    onSlideshow: (List<FileDto>) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // At the root Back is not handled here, so the activity finishes (leaves the app).
    BackHandler(enabled = state.path.size > 1) { vm.up() }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                state.path.joinToString(" › ") { it.name },
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (state.media.any { it.isImage() }) {
                Button(onClick = { onSlideshow(state.media) }) { Text("▶ Slideshow") }
            }
        }
        Spacer(Modifier.height(16.dp))
        val error = state.error
        when {
            error != null -> ErrorPanel(error, onRetry = vm::retry, modifier = Modifier.fillMaxSize())
            state.tileCount == 0 -> CenteredMessage(if (state.loading) "Loading…" else "No photos or videos here")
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
