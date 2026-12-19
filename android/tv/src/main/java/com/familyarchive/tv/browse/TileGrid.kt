@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.browse

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Card
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FileDto
import com.familyarchive.core.api.FolderDto
import com.familyarchive.tv.R

private const val COLUMNS = 5

/**
 * The 5-column grid of folders then media used by Folders and Recent. Focuses [BrowserState.focusKey]'s tile
 * (or the first) once per shown listing; [onTileFocused] gets the grid index for prefetching.
 */
@Composable
fun TileGrid(
    state: BrowserState,
    baseUrl: String,
    api: ArchiveApi,
    onTileFocused: (Int) -> Unit,
    onOpenFolder: (FolderDto) -> Unit,
    onOpenMedia: (FileDto) -> Unit,
) {
    val gridState = rememberLazyGridState()
    var infoFile by remember { mutableStateOf<FileDto?>(null) }
    infoFile?.let { FileInfoPanel(api, it, onDismiss = { infoFile = null }) }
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
                onFocused = { onTileFocused(i) },
                onClick = { onOpenFolder(folder) },
            ) { FolderTile(folder) }
        }
        itemsIndexed(state.media, key = { _, f -> mediaKey(f.id) }) { j, file ->
            val i = state.folders.size + j
            Tile(
                requestFocus = pendingFocus && i == target,
                onFocusRequested = { pendingFocus = false },
                onFocused = { onTileFocused(i) },
                onClick = { onOpenMedia(file) },
                onLongClick = { infoFile = file },
                caption = file.name,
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
    onLongClick: (() -> Unit)? = null,
    caption: String? = null,
    content: @Composable () -> Unit,
) {
    val requester = remember { FocusRequester() }
    Column {
        Card(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = Modifier
                .aspectRatio(16f / 9f)
                .focusRequester(requester)
                .onFocusChanged { if (it.isFocused) onFocused() },
        ) {
            Box(Modifier.fillMaxSize()) { content() }
        }
        if (caption != null) {
            Text(
                caption,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp),
            )
        }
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
            // No thumbnail: the caption under the tile carries the name.
            Text(if (file.isPdf()) "📄" else "🖼", fontSize = 40.sp, modifier = Modifier.align(Alignment.Center))
        }
        if (file.isVideo()) {
            Image(
                Icons.Filled.PlayArrow,
                contentDescription = stringResource(R.string.tile_video),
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
