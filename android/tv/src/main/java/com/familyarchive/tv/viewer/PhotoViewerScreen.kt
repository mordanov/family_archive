@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.R
import com.familyarchive.tv.browse.isImage
import com.familyarchive.tv.browse.posterUrl

/**
 * Full-screen photos and video posters of [items]. ◀ ▶ move, OK plays a video ([onPlay]) or toggles the info bar,
 * ▼ / ⏯ start the slideshow ([onSlideshow]) when there are photos. Indexes are into [items].
 * Back calls [onClose] with the shown file.
 */
@Composable
fun PhotoViewerScreen(
    streamUrls: StreamUrls,
    baseUrl: String,
    items: List<FileDto>,
    startIndex: Int,
    onPlay: (Int) -> Unit,
    onSlideshow: (Int) -> Unit,
    onClose: (FileDto) -> Unit,
) {
    var state by remember(items, startIndex) { mutableStateOf(ViewerState(items, startIndex)) }
    val hasImages = remember(items) { items.any { it.isImage() } }
    val focus = remember { FocusRequester() }
    BackHandler { onClose(state.current) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val isImage = state.current.isImage()
                when (event.key) {
                    Key.DirectionRight -> { state = state.next(); true }
                    Key.DirectionLeft -> { state = state.previous(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (isImage) state = state.toggleInfo() else onPlay(state.index)
                        true
                    }
                    Key.MediaPlay, Key.MediaPlayPause -> {
                        if (!isImage) onPlay(state.index) else if (hasImages) onSlideshow(state.index)
                        true
                    }
                    Key.DirectionDown -> {
                        if (hasImages) onSlideshow(state.index)
                        true
                    }
                    else -> false
                }
            },
    ) {
        val file = state.current
        if (file.isImage()) FullHdImage(file, streamUrls) else VideoPoster(file, baseUrl)
        if (state.showInfo) InfoBar(state, Modifier.align(Alignment.BottomStart))
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun VideoPoster(file: FileDto, baseUrl: String) {
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = posterUrl(baseUrl, file),
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        Text(
            stringResource(R.string.viewer_ok_to_play),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .align(Alignment.Center)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                .padding(16.dp),
        )
    }
}

@Composable
private fun InfoBar(state: ViewerState, modifier: Modifier) {
    val file = state.current
    Column(
        modifier
            .padding(32.dp)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(file.name, style = MaterialTheme.typography.titleLarge)
        Text(
            listOf(formatDate(file.createdAt), formatSize(file.sizeBytes, units = stringArrayResource(R.array.size_units).asList()), state.positionLabel)
                .filter { it.isNotEmpty() }
                .joinToString("  ·  "),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(stringResource(R.string.viewer_hint), style = MaterialTheme.typography.bodyMedium)
    }
}
