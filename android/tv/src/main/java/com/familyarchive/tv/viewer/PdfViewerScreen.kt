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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.imageLoader
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.R
import com.familyarchive.tv.browse.pdfPageUrl
import com.familyarchive.tv.net.requestError
import com.familyarchive.tv.ui.ErrorPanel
import com.familyarchive.tv.ui.text

/** A PDF as the server's page images. ◀ ▶ turn pages, OK toggles the info bar, Back calls [onClose]. */
@Composable
fun PdfViewerScreen(api: ArchiveApi, baseUrl: String, file: FileDto, onClose: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    val loaded by produceState<Result<Int>?>(null, file.id, attempt) {
        value = null
        value = loadPdfPageCount(api, file.id)
    }
    val result = loaded
    BackHandler { onClose() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val count = result?.getOrNull()
        when {
            result == null -> CenteredMessage(stringResource(R.string.loading))
            count == null -> ErrorPanel(requestError(result.exceptionOrNull()!!).text(), onRetry = { attempt++ }, modifier = Modifier.fillMaxSize())
            else -> PdfPageView(baseUrl, file, count)
        }
    }
}

@Composable
private fun PdfPageView(baseUrl: String, file: FileDto, count: Int) {
    var pages by remember(file.id, count) { mutableStateOf(PdfPages(count)) }
    var failed by remember(file.id, pages.index) { mutableStateOf(false) }
    var zoom by remember(file.id) { mutableStateOf(PdfZoom()) }
    val focus = remember { FocusRequester() }
    val context = LocalContext.current

    // Warm the next page so ▶ is instant.
    LaunchedEffect(file.id, pages.index) {
        if (pages.index < count - 1) context.imageLoader.enqueue(fullHdRequest(context, pdfPageUrl(baseUrl, file.id, pages.index + 1)))
    }

    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val step = PdfZoom.PAN_STEP
                when (event.key) {
                    Key.DirectionRight -> {
                        if (zoom.panning) zoom = zoom.pan(step, 0f) else { pages = pages.next(); zoom = zoom.newPage() }
                        true
                    }
                    Key.DirectionLeft -> {
                        if (zoom.panning) zoom = zoom.pan(-step, 0f) else { pages = pages.previous(); zoom = zoom.newPage() }
                        true
                    }
                    Key.DirectionUp -> { zoom = if (zoom.panning) zoom.pan(0f, -step) else zoom.zoomIn(); true }
                    Key.DirectionDown -> { zoom = if (zoom.panning) zoom.pan(0f, step) else zoom.zoomOut(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (zoom.zoomed) zoom = zoom.togglePan() else pages = pages.toggleInfo()
                        true
                    }
                    else -> false
                }
            },
    ) {
        if (failed) {
            CenteredMessage(stringResource(R.string.viewer_cannot_show))
        } else {
            CenteredMessage(stringResource(R.string.loading)) // behind the page until it is decoded
            AsyncImage(
                model = fullHdRequest(context, pdfPageUrl(baseUrl, file.id, pages.index)),
                contentDescription = "${file.name} ${pages.label}",
                contentScale = ContentScale.Fit,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = -zoom.panX * size.width
                    translationY = -zoom.panY * size.height
                },
            )
        }
        if (pages.showInfo || zoom.zoomed) {
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(32.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(file.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    if (zoom.zoomed) "${pages.label}  ·  ${(zoom.scale * 100).toInt()}%" else pages.label,
                    style = MaterialTheme.typography.bodyLarge,
                )
                val hint = when {
                    zoom.panning -> R.string.pdf_hint_pan
                    zoom.zoomed -> R.string.pdf_hint_zoomed
                    else -> R.string.pdf_hint
                }
                Text(stringResource(hint), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
