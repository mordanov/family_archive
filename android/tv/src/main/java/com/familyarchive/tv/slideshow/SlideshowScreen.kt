@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.slideshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.imageLoader
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.R
import com.familyarchive.tv.ui.KeepScreenOn
import com.familyarchive.tv.viewer.CenteredMessage
import com.familyarchive.tv.viewer.FullHdImage
import com.familyarchive.tv.viewer.StreamUrls
import com.familyarchive.tv.viewer.fullHdRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private val SLIDESHOW_KEYS = setOf(
    Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown,
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlay, Key.MediaPause, Key.MediaPlayPause,
)

/**
 * Images of [items] every 5 s, starting at [start] (videos skipped). Any remote key pauses; while paused
 * ◀ ▶ step and OK resumes. Back calls [onClose] with the photo on screen (null if there were no images).
 */
@Composable
fun SlideshowScreen(items: List<FileDto>, start: Int, streamUrls: StreamUrls, onClose: (FileDto?) -> Unit) {
    var show by remember(items, start) { mutableStateOf(SlideshowState.from(items, start)) }
    BackHandler { onClose(show?.current) }
    val current = show
    if (current == null) {
        CenteredMessage(stringResource(R.string.slideshow_empty))
        return
    }
    KeepScreenOn()
    val context = LocalContext.current
    LaunchedEffect(current.index, current.paused) {
        if (current.paused) return@LaunchedEffect
        // Load the next slide in the background so the switch is instant.
        try {
            context.imageLoader.enqueue(fullHdRequest(context, streamUrls.forFile(current.next().current.id)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The slide itself shows the error when its turn comes.
        }
        delay(SLIDE_MS)
        show = current.next()
    }

    val focus = remember { FocusRequester() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { event ->
                // Back (and volume etc.) are left alone: BackHandler and the system handle them.
                if (event.type != KeyEventType.KeyDown || event.key !in SLIDESHOW_KEYS) return@onKeyEvent false
                val s = show ?: return@onKeyEvent false
                show = when {
                    !s.paused -> s.pause()
                    event.key == Key.DirectionRight -> s.next()
                    event.key == Key.DirectionLeft -> s.previous()
                    event.key in setOf(Key.DirectionUp, Key.DirectionDown, Key.MediaPause) -> s
                    else -> s.resume()
                }
                true
            },
    ) {
        FullHdImage(current.current, streamUrls)
        if (current.paused) {
            Text(
                stringResource(R.string.slideshow_paused),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(32.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(16.dp),
            )
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
