@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.player

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.R
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.ui.text
import com.familyarchive.tv.viewer.CenteredMessage
import com.familyarchive.tv.viewer.StreamUrls
import com.familyarchive.tv.viewer.formatDuration
import kotlinx.coroutines.delay

private const val RESUME_TOAST_MS = 3_000L

/**
 * Full-screen video. ◀ ▶ (and ⏪ ⏩) seek 10 s, OK / ⏯ play-pause, Back calls [onClose].
 * The position is saved every 10 s while playing, when the app goes to the background and on exit.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(graph: TvGraph, file: FileDto, streamUrls: StreamUrls, onClose: () -> Unit) {
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val session = remember(file.id) {
        VideoSession(context, graph.http, file, streamUrls, graph.positions, uiScope, graph.appScope)
    }
    DisposableEffect(session) { onDispose { session.release() } }
    BackHandler { onClose() }

    // The resume position while its toast is shown.
    var toast by remember(file.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(session) {
        val resumeAt = session.start() ?: return@LaunchedEffect
        toast = resumeAt
        delay(RESUME_TOAST_MS)
        toast = null
    }
    LaunchedEffect(session) {
        while (true) {
            delay(SAVE_EVERY_MS)
            if (session.isPlaying) session.save()
        }
    }
    // Home / input switch: keep the position and stop the sound.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        session.save()
        session.player.pause()
    }

    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    val focus = remember { FocusRequester() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val handled = when (event.key) {
                    Key.DirectionLeft, Key.MediaRewind -> { session.player.seekBack(); true }
                    Key.DirectionRight, Key.MediaFastForward -> { session.player.seekForward(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause -> { session.togglePlayPause(); true }
                    Key.MediaPlay -> { session.player.play(); true }
                    Key.MediaPause -> { session.player.pause(); true }
                    Key.DirectionUp, Key.DirectionDown -> true
                    else -> false
                }
                if (handled) playerView?.showController()
                handled
            },
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = session.player
                    // Compose handles the keys; the built-in controller only shows the progress bar.
                    isFocusable = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    setControllerShowTimeoutMs(RESUME_TOAST_MS.toInt())
                    playerView = this
                }
            },
            update = { it.keepScreenOn = session.isPlaying },
            modifier = Modifier.fillMaxSize(),
        )
        val error = session.error
        if (error != null) {
            Box(Modifier.fillMaxSize().background(Color.Black)) { CenteredMessage(error.text()) }
        }
        val resumedAt = toast
        if (resumedAt != null && error == null) {
            Text(
                stringResource(R.string.player_resume, formatDuration(resumedAt)),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(32.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(16.dp),
            )
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
