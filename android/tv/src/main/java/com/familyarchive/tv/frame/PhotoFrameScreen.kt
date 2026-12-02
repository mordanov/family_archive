package com.familyarchive.tv.frame

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.SuccessResult
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.tv.R
import com.familyarchive.tv.net.RequestError
import com.familyarchive.tv.net.requestError
import com.familyarchive.tv.ui.text
import com.familyarchive.tv.ui.KeepScreenOn
import com.familyarchive.tv.viewer.CenteredMessage
import com.familyarchive.tv.viewer.StreamUrls
import com.familyarchive.tv.viewer.fullHdRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val CROSSFADE_MS = 1_000

/** A photo that failed to load is skipped after this pause instead of a full [FRAME_MS]. */
private const val SKIP_MS = 1_000L

private data class FrameSlide(val fileId: Long, val url: String)

/** What is shown until the first photo is on screen. */
private sealed interface FrameStatus {
    data object Loading : FrameStatus
    data object Empty : FrameStatus
    data class Failed(val error: RequestError) : FrameStatus
}

/**
 * Random photos every 10 s with a cross-fade, forever. Used by the Photo frame tab (the caller adds Back)
 * and by the screensaver. A photo is switched in only after it is fully loaded; errors keep the last photo.
 */
@Composable
fun PhotoFrameScreen(api: ArchiveApi, streamUrls: StreamUrls) {
    KeepScreenOn()
    val context = LocalContext.current
    val frame = remember(api) { PhotoFrame(api) }
    var slide by remember { mutableStateOf<FrameSlide?>(null) }
    var status by remember { mutableStateOf<FrameStatus>(FrameStatus.Loading) }
    val lifecycleOwner = LocalLifecycleOwner.current

    // Pause while stopped (Home, dream ended) so we don't keep fetching and decoding in the background.
    LaunchedEffect(frame, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val wait = try {
                    val file = frame.next()
                    if (file == null) {
                        status = FrameStatus.Empty
                        FRAME_MS
                    } else {
                        val url = streamUrls.forFile(file.id)
                        if (context.imageLoader.execute(fullHdRequest(context, url)) is SuccessResult) {
                            slide = FrameSlide(file.id, url)
                            FRAME_MS
                        } else {
                            SKIP_MS
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    status = FrameStatus.Failed(requestError(e))
                    FRAME_MS
                }
                delay(wait)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (slide == null) {
            CenteredMessage(
                when (val s = status) {
                    FrameStatus.Loading -> stringResource(R.string.loading)
                    FrameStatus.Empty -> stringResource(R.string.frame_empty)
                    is FrameStatus.Failed -> s.error.text()
                },
            )
        }
        Crossfade(targetState = slide, animationSpec = tween(CROSSFADE_MS), label = "photo-frame") { shown ->
            if (shown != null) {
                AsyncImage(
                    model = fullHdRequest(context, shown.url),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
