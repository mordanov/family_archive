package com.familyarchive.uploader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.familyarchive.uploader.AppGraph
import com.familyarchive.uploader.R
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FolderDto
import com.familyarchive.uploader.settings.FolderRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** Browse archive folders from the root and pick one (auto-upload and share folders). */
@Composable
fun FolderPicker(api: ArchiveApi, onCancel: () -> Unit, onPicked: (FolderRef) -> Unit) {
    val rootName = stringResource(R.string.archive_root)
    var path by remember { mutableStateOf(listOf(FolderDto(AppGraph.ROOT_FOLDER_ID, null, rootName))) }
    var children by remember { mutableStateOf<List<FolderDto>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val current = path.last()

    LaunchedEffect(current.id) {
        children = null
        error = null
        try {
            children = api.listChildren(current.id).folders.sortedBy { it.name.lowercase() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }
    BackHandler { if (path.size > 1) path = path.dropLast(1) else onCancel() }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(path.joinToString(" / ") { it.name }, style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onPicked(FolderRef(current.id, path.joinToString("/") { it.name })) }) { Text(stringResource(R.string.use_this_folder)) }
            OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        }
        error?.let { Text(stringResource(R.string.folders_load_failed, it), color = MaterialTheme.colorScheme.error) }
        if (children == null && error == null) CircularProgressIndicator()
        LazyColumn {
            items(children.orEmpty(), key = { it.id }) { folder ->
                Text(
                    folder.name,
                    Modifier.fillMaxWidth().clickable { path = path + folder }.padding(vertical = 12.dp),
                )
            }
        }
    }
}

/** Albums with photos/videos; checking one sets its watermark to now. */
@Composable
fun AlbumPicker(graph: AppGraph, onDone: () -> Unit) {
    val settings = graph.settings
    var enabled by remember { mutableStateOf(settings.albums().map { it.name }.toSet()) }
    var names by remember { mutableStateOf<List<String>?>(null) }

    LaunchedEffect(Unit) {
        names = withContext(Dispatchers.IO) {
            try {
                graph.media.albumNames()
            } catch (e: SecurityException) {
                emptyList()
            }
        }
    }
    BackHandler(onBack = onDone)

    fun toggle(name: String) {
        if (name in enabled) {
            settings.disableAlbum(name)
            enabled = enabled - name
        } else {
            settings.enableAlbum(name)
            enabled = enabled + name
        }
    }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.albums_to_upload), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.albums_hint),
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = onDone) { Text(stringResource(R.string.done)) }
        val all = (names.orEmpty() + enabled).distinct().sorted()
        when {
            names == null -> CircularProgressIndicator()
            all.isEmpty() -> Text(stringResource(R.string.no_albums))
        }
        LazyColumn {
            items(all, key = { it }) { name ->
                Row(
                    Modifier.fillMaxWidth().clickable { toggle(name) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = name in enabled, onCheckedChange = { toggle(name) })
                    Text(name)
                }
            }
        }
    }
}
