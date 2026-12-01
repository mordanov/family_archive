@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Card
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.familyarchive.core.api.FileDto
import com.familyarchive.core.api.FolderDto
import com.familyarchive.tv.ui.ErrorPanel

private const val COLUMNS = 5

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
            else -> BrowseGrid(state, baseUrl, vm, onOpenMedia)
        }
    }
}

@Composable
private fun BrowseGrid(state: BrowserState, baseUrl: String, vm: BrowseViewModel, onOpenMedia: (FileDto) -> Unit) {
    val gridState = rememberLazyGridState()
    val target = state.focusKey?.let(state::indexOfKey)?.takeIf { it >= 0 } ?: 0
    // One focus request per shown folder / restored tile; page appends keep the user's focus.
    var pendingFocus by remember(state.path, state.focusKey) { mutableStateOf(true) }
    LaunchedEffect(state.path, state.focusKey) { gridState.scrollToItem(target) }

    LazyVerticalGrid(
        columns = GridCells.Fixed(COLUMNS),
        state = gridState,
        contentPadding = PaddingValues(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(state.folders, key = { _, f -> folderKey(f.id) }) { i, folder ->
            Tile(
                requestFocus = pendingFocus && i == target,
                onFocusRequested = { pendingFocus = false },
                onFocused = { vm.onTileFocused(i) },
                onClick = { vm.open(folder) },
            ) { FolderTile(folder) }
        }
        itemsIndexed(state.media, key = { _, f -> mediaKey(f.id) }) { j, file ->
            val i = state.folders.size + j
            Tile(
                requestFocus = pendingFocus && i == target,
                onFocusRequested = { pendingFocus = false },
                onFocused = { vm.onTileFocused(i) },
                onClick = {
                    vm.focus(mediaKey(file.id))
                    onOpenMedia(file)
                },
            ) { MediaTile(file, baseUrl) }
        }
    }
}

@Composable
private fun Tile(
    requestFocus: Boolean,
    onFocusRequested: () -> Unit,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val requester = remember { FocusRequester() }
    Card(
        onClick = onClick,
        modifier = Modifier
            .aspectRatio(16f / 9f)
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onFocused() },
    ) {
        Box(Modifier.fillMaxSize()) { content() }
    }
    if (requestFocus) {
        LaunchedEffect(Unit) {
            requester.requestFocus()
            onFocusRequested()
        }
    }
}

@Composable
private fun FolderTile(folder: FolderDto) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("📁", fontSize = 40.sp)
        Text(folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun MediaTile(file: FileDto, baseUrl: String) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (file.hasThumbnail) {
            AsyncImage(
                model = thumbnailUrl(baseUrl, file.id),
                contentDescription = file.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                file.name,
                modifier = Modifier.align(Alignment.Center).padding(12.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        if (file.isVideo()) {
            Image(
                Icons.Filled.PlayArrow,
                contentDescription = "Video",
                colorFilter = ColorFilter.tint(Color.White),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(48.dp)
                    .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                    .padding(8.dp),
            )
        }
    }
}
