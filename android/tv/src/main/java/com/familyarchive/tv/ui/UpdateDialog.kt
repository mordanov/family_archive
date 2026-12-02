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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.familyarchive.core.update.UpdateController
import com.familyarchive.core.update.UpdateFailure
import com.familyarchive.core.update.UpdateState
import com.familyarchive.core.update.perform
import com.familyarchive.tv.R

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
            stringResource(R.string.update_available_title),
            stringResource(R.string.update_available_message, s.update.versionCode),
            stringResource(R.string.update_accept) to updates::accept,
            stringResource(R.string.update_later) to updates::later,
            onBack = updates::later,
        )
        is UpdateState.Downloading -> Panel(
            stringResource(R.string.update_downloading_title),
            stringResource(R.string.update_percent, s.percent),
            stringResource(R.string.update_cancel) to updates::later,
            onBack = updates::later,
        )
        is UpdateState.Ready -> {
            LaunchedEffect(s.autoInstall) { if (s.autoInstall) install() }
            Panel(
                stringResource(R.string.update_ready_title),
                when {
                    noScreen -> stringResource(R.string.update_no_installer)
                    s.needsPermission -> stringResource(R.string.update_needs_permission)
                    else -> stringResource(R.string.update_downloaded, s.update.versionCode)
                },
                stringResource(R.string.update_install) to ::install,
                stringResource(R.string.update_later) to updates::later,
                onBack = updates::later,
            )
        }
        is UpdateState.Failed -> Panel(
            stringResource(R.string.update_failed_title),
            when (s.reason) {
                UpdateFailure.DOWNLOAD -> stringResource(R.string.update_download_failed, s.detail.orEmpty())
                UpdateFailure.NOT_THIS_APP -> stringResource(R.string.update_not_this_app)
            },
            stringResource(R.string.retry) to updates::accept,
            stringResource(R.string.update_close) to updates::later,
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
