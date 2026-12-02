package com.familyarchive.uploader.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.familyarchive.uploader.AppGraph
import com.familyarchive.uploader.R
import com.familyarchive.uploader.media.hasFullMediaAccess
import com.familyarchive.uploader.queue.UploadError
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadStatus
import kotlinx.coroutines.launch

private fun autoUploadPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 34) {
        // Requesting USER_SELECTED too lets Android 14+ offer partial access instead of mapping it to a denial.
        arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            Manifest.permission.ACCESS_MEDIA_LOCATION, Manifest.permission.POST_NOTIFICATIONS,
        )
    } else if (Build.VERSION.SDK_INT >= 33) {
        arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.ACCESS_MEDIA_LOCATION, Manifest.permission.POST_NOTIFICATIONS,
        )
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

@Composable
fun HomeScreen(
    graph: AppGraph,
    shareNotReady: Boolean,
    onPickFolder: () -> Unit,
    onPickShareFolder: () -> Unit,
    onPickAlbums: () -> Unit,
) {
    val settings = graph.settings
    val scope = rememberCoroutineScope()
    var auto by remember { mutableStateOf(settings.autoUploadEnabled) }
    var mobile by remember { mutableStateOf(settings.allowMobileData) }
    var albumFolders by remember { mutableStateOf(settings.keepAlbumFolders) }
    var fullAccessNeeded by remember { mutableStateOf(false) }
    // Re-read each time we come back from a picker (this composable leaves the composition meanwhile).
    val folder = remember { settings.destinationFolder }
    val shareFolder = remember { settings.shareFolder }
    val albums = remember { settings.albums().map { it.name } }
    val recent by remember { graph.queue.observeRecent() }.collectAsStateWithLifecycle(initialValue = emptyList())

    val context = LocalContext.current
    var fullAccess by remember { mutableStateOf(hasFullMediaAccess(context)) }
    // Access can be changed in system settings while we are in the background.
    LifecycleResumeEffect(Unit) {
        fullAccess = hasFullMediaAccess(context)
        onPauseOrDispose {}
    }

    val askPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        fullAccess = hasFullMediaAccess(context)
        if (fullAccess) {
            settings.autoUploadEnabled = true
            auto = true
            fullAccessNeeded = false
            graph.applySettings()
        } else if (!auto) {
            fullAccessNeeded = true
        }
    }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
        SettingRow(stringResource(R.string.auto_upload), auto) { on ->
            if (on) {
                askPermissions.launch(autoUploadPermissions())
            } else {
                settings.autoUploadEnabled = false
                auto = false
                graph.applySettings()
            }
        }
        SettingRow(stringResource(R.string.use_mobile_data), mobile) { on ->
            settings.allowMobileData = on
            mobile = on
            graph.applySettings(restartUploads = true)
        }
        Text(stringResource(R.string.auto_upload_folder, folder?.label ?: stringResource(R.string.not_chosen)))
        OutlinedButton(onClick = onPickFolder) { Text(stringResource(R.string.choose_folder)) }
        Text(stringResource(R.string.albums_list, if (albums.isEmpty()) stringResource(R.string.albums_none) else albums.joinToString(", ")))
        OutlinedButton(onClick = onPickAlbums) { Text(stringResource(R.string.choose_albums)) }
        SettingRow(
            stringResource(
                R.string.keep_album_folders,
                folder?.label ?: stringResource(R.string.keep_album_folders_folder),
                albums.firstOrNull() ?: stringResource(R.string.keep_album_folders_album),
            ),
            albumFolders,
        ) { on ->
            settings.keepAlbumFolders = on
            albumFolders = on
        }
        if (auto && !fullAccess) {
            Text(stringResource(R.string.full_access_needed), color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { askPermissions.launch(autoUploadPermissions()) }) {
                Text(stringResource(R.string.allow_access))
            }
        }
        if (auto && folder == null) Text(stringResource(R.string.choose_folder_to_start), color = MaterialTheme.colorScheme.error)
        if (auto && albums.isEmpty()) Text(stringResource(R.string.choose_at_least_one_album), color = MaterialTheme.colorScheme.error)
        if (fullAccessNeeded) Text(stringResource(R.string.full_access_needed), color = MaterialTheme.colorScheme.error)
        HorizontalDivider()
        Text(stringResource(R.string.share_folder, shareFolder?.label ?: stringResource(R.string.not_chosen)))
        OutlinedButton(onClick = onPickShareFolder) { Text(stringResource(R.string.choose_share_folder)) }
        if (shareNotReady) Text(stringResource(R.string.share_not_ready), color = MaterialTheme.colorScheme.error)
        HorizontalDivider()
        LanguagePicker()
        HorizontalDivider()
        LazyColumn {
            items(recent, key = { it.id }) { item -> RecentRow(item) { scope.launch { graph.retry(item) } } }
        }
    }
}

@Composable
private fun SettingRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun RecentRow(item: UploadItem, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val status = stringResource(statusLabel(item.status))
            Text(
                item.error?.let { stringResource(R.string.status_with_error, status, errorLabel(it)) } ?: status,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (item.status == UploadStatus.FAILED) TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

private fun statusLabel(status: String): Int = when (status) {
    UploadStatus.PENDING -> R.string.status_pending
    UploadStatus.UPLOADING -> R.string.status_uploading
    UploadStatus.DONE -> R.string.status_done
    UploadStatus.SKIPPED -> R.string.status_skipped
    else -> R.string.status_failed
}

@Composable
private fun errorLabel(error: String): String = when (error) {
    UploadError.TOO_LARGE -> stringResource(R.string.error_too_large)
    UploadError.SOURCE_CHANGED -> stringResource(R.string.error_source_changed)
    UploadError.SOURCE_MISSING -> stringResource(R.string.error_source_missing)
    UploadError.NETWORK -> stringResource(R.string.error_network)
    else -> error
}
