package com.familyarchive.uploader.ui

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.familyarchive.core.update.UpdateController
import com.familyarchive.core.update.UpdateState
import com.familyarchive.core.update.perform

/** Offers a newer release, downloads it and hands it to the system installer. */
@Composable
fun UpdateDialog(updates: UpdateController) {
    val state by updates.state.collectAsState()
    val activity = LocalContext.current as Activity
    var noScreen by remember { mutableStateOf(false) }
    fun install() {
        val step = updates.install() ?: return
        noScreen = !activity.perform(step)
    }

    when (val s = state) {
        UpdateState.None -> {}
        is UpdateState.Available -> AlertDialog(
            onDismissRequest = updates::later,
            title = { Text("Update available") },
            text = { Text("A new version (${s.update.versionCode}) of Family Archive is available.") },
            confirmButton = { TextButton(onClick = updates::accept) { Text("Update") } },
            dismissButton = { TextButton(onClick = updates::later) { Text("Later") } },
        )
        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading update") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("${s.percent}%")
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = updates::later) { Text("Cancel") } },
        )
        is UpdateState.Ready -> {
            LaunchedEffect(s.autoInstall) { if (s.autoInstall) install() }
            AlertDialog(
                onDismissRequest = updates::later,
                title = { Text("Update ready") },
                text = {
                    Text(
                        when {
                            noScreen -> "This device cannot open the installer. Install the app from the website."
                            s.needsPermission -> "Allow Family Archive to install apps, come back and tap Install."
                            else -> "Version ${s.update.versionCode} is downloaded."
                        },
                    )
                },
                confirmButton = { TextButton(onClick = ::install) { Text("Install") } },
                dismissButton = { TextButton(onClick = updates::later) { Text("Later") } },
            )
        }
        is UpdateState.Failed -> AlertDialog(
            onDismissRequest = updates::later,
            title = { Text("Update failed") },
            text = { Text(s.message, color = MaterialTheme.colorScheme.error) },
            confirmButton = { TextButton(onClick = updates::accept) { Text("Retry") } },
            dismissButton = { TextButton(onClick = updates::later) { Text("Close") } },
        )
    }
}
