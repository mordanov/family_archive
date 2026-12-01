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
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.browse.isImage
import com.familyarchive.tv.browse.posterUrl
import kotlinx.coroutines.CancellationException

/** Full-screen photo; ◀ ▶ move within [items], OK toggles the info bar, Back calls [onClose] with the shown file. */
@Composable
fun PhotoViewerScreen(
    api: ArchiveApi,
    baseUrl: String,
    items: List<FileDto>,
    startIndex: Int,
    onClose: (FileDto) -> Unit,
) {
    var state by remember(items) { mutableStateOf(ViewerState(items, startIndex)) }
    val streamUrls = remember(api) { StreamUrls(api) }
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
                when (event.key) {
                    Key.DirectionRight -> { state = state.next(); true }
                    Key.DirectionLeft -> { state = state.previous(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { state = state.toggleInfo(); true }
                    else -> false
                }
            },
    ) {
        val file = state.current
        if (file.isImage()) FullImage(file, streamUrls) else VideoPoster(file, baseUrl)
        if (state.showInfo) InfoBar(state, Modifier.align(Alignment.BottomStart))
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun FullImage(file: FileDto, streamUrls: StreamUrls) {
    // null = loading; "" = the URL could not be fetched.
    val url by produceState<String?>(null, file.id) {
        value = try {
            streamUrls.forFile(file.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
    }
    var failed by remember(file.id) { mutableStateOf(false) }
    val context = LocalContext.current
    when {
        failed || url == "" -> Message("Cannot show this file")
        url == null -> Message("Loading…")
        else -> AsyncImage(
            // Decode at most 1920×1080: a 4000 px photo would not fit in the TV's memory budget.
            model = ImageRequest.Builder(context).data(url).size(1920, 1080).precision(Precision.INEXACT).build(),
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            onError = { failed = true },
            modifier = Modifier.fillMaxSize(),
        )
    }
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
            "Video playback comes in the next update",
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
            listOf(formatDate(file.createdAt), formatSize(file.sizeBytes), state.positionLabel)
                .filter { it.isNotEmpty() }
                .joinToString("  ·  "),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.titleLarge)
    }
}
