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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.familyarchive.core.update.UpdateController
import com.familyarchive.core.update.UpdateFailure
import com.familyarchive.core.update.UpdateState
import com.familyarchive.core.update.perform
import com.familyarchive.uploader.R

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
            title = { Text(stringResource(R.string.update_available)) },
            text = { Text(stringResource(R.string.update_available_text, s.update.versionCode)) },
            confirmButton = { TextButton(onClick = updates::accept) { Text(stringResource(R.string.update)) } },
            dismissButton = { TextButton(onClick = updates::later) { Text(stringResource(R.string.later)) } },
        )
        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.update_downloading)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.percent, s.percent))
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = updates::later) { Text(stringResource(R.string.cancel)) } },
        )
        is UpdateState.Ready -> {
            LaunchedEffect(s.autoInstall) { if (s.autoInstall) install() }
            AlertDialog(
                onDismissRequest = updates::later,
                title = { Text(stringResource(R.string.update_ready)) },
                text = {
                    Text(
                        when {
                            noScreen -> stringResource(R.string.update_no_installer)
                            s.needsPermission -> stringResource(R.string.update_needs_permission)
                            else -> stringResource(R.string.update_downloaded, s.update.versionCode)
                        },
                    )
                },
                confirmButton = { TextButton(onClick = ::install) { Text(stringResource(R.string.install)) } },
                dismissButton = { TextButton(onClick = updates::later) { Text(stringResource(R.string.later)) } },
            )
        }
        is UpdateState.Failed -> AlertDialog(
            onDismissRequest = updates::later,
            title = { Text(stringResource(R.string.update_failed)) },
            text = { Text(failureMessage(s), color = MaterialTheme.colorScheme.error) },
            confirmButton = { TextButton(onClick = updates::accept) { Text(stringResource(R.string.retry)) } },
            dismissButton = { TextButton(onClick = updates::later) { Text(stringResource(R.string.close)) } },
        )
    }
}

@Composable
private fun failureMessage(s: UpdateState.Failed): String = when (s.reason) {
    UpdateFailure.DOWNLOAD ->
        s.detail?.let { stringResource(R.string.update_download_failed_detail, it) }
            ?: stringResource(R.string.update_download_failed)
    UpdateFailure.NOT_THIS_APP -> stringResource(R.string.update_not_this_app)
}
