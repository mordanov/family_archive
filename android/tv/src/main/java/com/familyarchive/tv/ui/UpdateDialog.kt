@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.familyarchive.core.update.UpdateController
import com.familyarchive.core.update.UpdateState
import com.familyarchive.core.update.perform

/** Offers a newer release, downloads it and hands it to the system installer; driven by the remote. */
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
        is UpdateState.Available -> Panel(
            "Update available",
            "A new version (${s.update.versionCode}) of Family Archive is available.",
            "Update" to updates::accept,
            "Later" to updates::later,
            onBack = updates::later,
        )
        is UpdateState.Downloading -> Panel(
            "Downloading update",
            "${s.percent}%",
            "Cancel" to updates::later,
            onBack = updates::later,
        )
        is UpdateState.Ready -> {
            LaunchedEffect(s.autoInstall) { if (s.autoInstall) install() }
            Panel(
                "Update ready",
                when {
                    noScreen -> "This TV cannot open the installer. Install the app from a USB drive."
                    s.needsPermission ->
                        "Allow Family Archive to install apps (\"Unknown sources\"), come back and press Install."
                    else -> "Version ${s.update.versionCode} is downloaded."
                },
                "Install" to ::install,
                "Later" to updates::later,
                onBack = updates::later,
            )
        }
        is UpdateState.Failed -> Panel(
            "Update failed",
            s.message,
            "Retry" to updates::accept,
            "Close" to updates::later,
            onBack = updates::later,
        )
    }
}

/** A dialog with a focused first button (OK on the remote presses it). */
@Composable
private fun Panel(
    title: String,
    message: String,
    primary: Pair<String, () -> Unit>,
    secondary: Pair<String, () -> Unit>? = null,
    onBack: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = onBack) {
        Column(
            Modifier
                .widthIn(max = 640.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = primary.second, modifier = Modifier.focusRequester(focus)) { Text(primary.first) }
                secondary?.let { (label, action) -> OutlinedButton(onClick = action) { Text(label) } }
            }
        }
    }
    LaunchedEffect(title) { focus.requestFocus() }
}
