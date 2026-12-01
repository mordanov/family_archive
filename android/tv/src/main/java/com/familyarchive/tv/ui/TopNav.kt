@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.FilterChip
import androidx.tv.material3.Text

/** Folders / Recent / Photo frame above the grids; reached with ▲ from the first row of tiles. */
@Composable
fun TopNav(current: Section, onSection: (Section) -> Unit, onPhotoFrame: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilterChip(selected = current == Section.Folders, onClick = { onSection(Section.Folders) }) { Text("Folders") }
        FilterChip(selected = current == Section.Recent, onClick = { onSection(Section.Recent) }) { Text("Recent") }
        FilterChip(selected = false, onClick = onPhotoFrame) { Text("Photo frame") }
    }
}
