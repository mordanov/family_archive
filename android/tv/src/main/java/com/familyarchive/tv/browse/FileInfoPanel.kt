@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.R
import com.familyarchive.tv.viewer.formatDate
import com.familyarchive.tv.viewer.formatSize

/** Name, size and date of [file] at once, then what the server tells about a video or PDF. Back / OK closes it. */
@Composable
fun FileInfoPanel(api: ArchiveApi, file: FileDto, onDismiss: () -> Unit) {
    val details by produceState<Details?>(null, file.id) { value = loadDetails(api, file) }
    val close = remember { FocusRequester() }
    val basics = listOf(formatSize(file.sizeBytes, units = stringArrayResource(R.array.size_units).asList()), formatDate(file.createdAt))
        .filter { it.isNotEmpty() }.joinToString("  ·  ")

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(min = 480.dp, max = 720.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(file.name, style = MaterialTheme.typography.titleLarge)
            if (basics.isNotEmpty()) Text(basics, style = MaterialTheme.typography.bodyLarge)
            when (val d = details) {
                null -> Text(stringResource(R.string.loading), style = MaterialTheme.typography.bodyLarge)
                is Details.Pages -> Text(stringResource(R.string.info_pages, d.count), style = MaterialTheme.typography.bodyLarge)
                is Details.Video -> if (d.facts.isEmpty) {
                    Text(stringResource(R.string.info_no_details), style = MaterialTheme.typography.bodyLarge)
                } else {
                    d.facts.duration?.let { Text(stringResource(R.string.info_duration, it), style = MaterialTheme.typography.bodyLarge) }
                    d.facts.video?.let { Text(stringResource(R.string.info_video, it), style = MaterialTheme.typography.bodyLarge) }
                    d.facts.audio?.let { Text(stringResource(R.string.info_audio, it), style = MaterialTheme.typography.bodyLarge) }
                }
                Details.Unavailable -> Text(stringResource(R.string.info_no_details), style = MaterialTheme.typography.bodyLarge)
                Details.Basic -> Unit
            }
            Button(onClick = onDismiss, modifier = Modifier.focusRequester(close)) { Text(stringResource(R.string.info_close)) }
        }
    }
    LaunchedEffect(Unit) { close.requestFocus() }
}
