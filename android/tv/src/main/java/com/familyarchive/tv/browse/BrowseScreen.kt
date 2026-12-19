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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.R
import com.familyarchive.tv.ui.ErrorPanel
import com.familyarchive.tv.ui.text
import com.familyarchive.tv.viewer.CenteredMessage

/**
 * The Folders grid. [onSlideshow] gets the folder's loaded media (shown only when it has images).
 * [guest] = the root crumb is the guest folder's own name; otherwise it is labelled "Home".
 */
@Composable
fun BrowseScreen(
    vm: BrowseViewModel,
    baseUrl: String,
    api: ArchiveApi,
    onOpenMedia: (FileDto) -> Unit,
    onSlideshow: (List<FileDto>) -> Unit,
    guest: Boolean = false,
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
            val home = stringResource(R.string.crumb_home)
            Text(
                state.path.withIndex().joinToString(" › ") { (i, crumb) -> if (i == 0 && !guest) home else crumb.name },
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (state.media.any { it.isImage() }) {
                Button(onClick = { onSlideshow(state.media) }) { Text(stringResource(R.string.browse_slideshow)) }
            }
        }
        Spacer(Modifier.height(16.dp))
        val error = state.error
        when {
            error != null -> ErrorPanel(error.text(), onRetry = vm::retry, modifier = Modifier.fillMaxSize())
            state.tileCount == 0 -> CenteredMessage(stringResource(if (state.loading) R.string.loading else R.string.browse_empty))
            else -> TileGrid(
                state,
                baseUrl,
                api,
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
