@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.FilterChip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/**
 * Folders / Recent / Photo frame above the grids; reached with ▲ from the first row of tiles.
 * A [guest] TV also shows a small, non-focusable "Гость" badge.
 */
@Composable
fun TopNav(
    current: Section,
    onSection: (Section) -> Unit,
    onPhotoFrame: () -> Unit,
    modifier: Modifier = Modifier,
    guest: Boolean = false,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(selected = current == Section.Folders, onClick = { onSection(Section.Folders) }) { Text("Folders") }
        FilterChip(selected = current == Section.Recent, onClick = { onSection(Section.Recent) }) { Text("Recent") }
        FilterChip(selected = false, onClick = onPhotoFrame) { Text("Photo frame") }
        if (guest) {
            Text(
                "Гость",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}
