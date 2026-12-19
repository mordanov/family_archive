package com.familyarchive.tv.recent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.browse.TileGrid
import com.familyarchive.tv.browse.mediaKey
import com.familyarchive.tv.R
import com.familyarchive.tv.ui.ErrorPanel
import com.familyarchive.tv.ui.text
import com.familyarchive.tv.viewer.CenteredMessage

/** The newest images and videos of the whole archive. */
@Composable
fun RecentScreen(vm: RecentViewModel, baseUrl: String, api: ArchiveApi, onOpenMedia: (FileDto) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val error = state.error
    when {
        error != null -> ErrorPanel(error.text(), onRetry = vm::retry, modifier = Modifier.fillMaxSize())
        state.tileCount == 0 -> CenteredMessage(stringResource(if (state.loading) R.string.loading else R.string.recent_empty))
        else -> TileGrid(
            state,
            baseUrl,
            api,
            onTileFocused = vm::onTileFocused,
            onOpenFolder = {},
            onOpenMedia = { file ->
                vm.focus(mediaKey(file.id))
                onOpenMedia(file)
            },
        )
    }
}
