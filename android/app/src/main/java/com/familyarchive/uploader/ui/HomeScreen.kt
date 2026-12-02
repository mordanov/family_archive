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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.familyarchive.uploader.AppGraph
import com.familyarchive.uploader.media.hasFullMediaAccess
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadStatus
import kotlinx.coroutines.launch

private const val FULL_ACCESS_NEEDED =
    "Auto-upload needs access to all photos and videos. Choose \"Allow all\" when asked (or in app settings)."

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
    shareNotice: String?,
    onPickFolder: () -> Unit,
    onPickShareFolder: () -> Unit,
    onPickAlbums: () -> Unit,
) {
    val settings = graph.settings
    val scope = rememberCoroutineScope()
    var auto by remember { mutableStateOf(settings.autoUploadEnabled) }
    var mobile by remember { mutableStateOf(settings.allowMobileData) }
    var albumFolders by remember { mutableStateOf(settings.keepAlbumFolders) }
    var message by remember { mutableStateOf<String?>(null) }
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
            message = null
            graph.applySettings()
        } else if (!auto) {
            message = FULL_ACCESS_NEEDED
        }
    }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Family Archive", style = MaterialTheme.typography.headlineSmall)
        SettingRow("Auto-upload new photos and videos", auto) { on ->
            if (on) {
                askPermissions.launch(autoUploadPermissions())
            } else {
                settings.autoUploadEnabled = false
                auto = false
                graph.applySettings()
            }
        }
        SettingRow("Use mobile data", mobile) { on ->
            settings.allowMobileData = on
            mobile = on
            graph.applySettings(restartUploads = true)
        }
        Text("Auto-upload folder: ${folder?.label ?: "not chosen"}")
        OutlinedButton(onClick = onPickFolder) { Text("Choose folder") }
        Text("Albums: " + if (albums.isEmpty()) "none" else albums.joinToString(", "))
        OutlinedButton(onClick = onPickAlbums) { Text("Choose albums") }
        SettingRow("Keep album folders (${folder?.label ?: "Folder"}/${albums.firstOrNull() ?: "Camera"})", albumFolders) { on ->
            settings.keepAlbumFolders = on
            albumFolders = on
        }
        if (auto && !fullAccess) {
            Text(FULL_ACCESS_NEEDED, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { askPermissions.launch(autoUploadPermissions()) }) { Text("Allow access") }
        }
        if (auto && folder == null) Text("Choose a folder to start uploading.", color = MaterialTheme.colorScheme.error)
        if (auto && albums.isEmpty()) Text("Choose at least one album.", color = MaterialTheme.colorScheme.error)
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        HorizontalDivider()
        Text("Folder for Share: ${shareFolder?.label ?: "not chosen"}")
        OutlinedButton(onClick = onPickShareFolder) { Text("Choose folder for Share") }
        shareNotice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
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
            Text(item.status + (item.error?.let { " — $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
        }
        if (item.status == UploadStatus.FAILED) TextButton(onClick = onRetry) { Text("Retry") }
    }
}
