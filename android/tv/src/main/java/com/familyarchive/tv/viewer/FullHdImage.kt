@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.viewer

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.R
import kotlinx.coroutines.CancellationException

/**
 * Decode at most 1920×1080: a 4000 px photo would not fit in the TV's memory budget. Every full-screen photo
 * (viewer, slideshow, photo frame and their preloads) uses this request, so preloads hit the same cache entry.
 */
fun fullHdRequest(context: Context, url: String): ImageRequest =
    ImageRequest.Builder(context).data(url).size(1920, 1080).precision(Precision.INEXACT).build()

/** A full-screen photo from its presigned URL, with loading / error text. */
@Composable
fun FullHdImage(file: FileDto, streamUrls: StreamUrls) {
    // null = loading; "" = the URL could not be fetched.
    @Suppress("ProduceStateDoesNotAssignValue") // false positive: `value` is assigned below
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
    val shown = url
    when {
        failed || shown == "" -> CenteredMessage(stringResource(R.string.viewer_cannot_show))
        shown == null -> CenteredMessage(stringResource(R.string.loading))
        else -> AsyncImage(
            model = fullHdRequest(context, shown),
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            onError = { failed = true },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.titleLarge)
    }
}
