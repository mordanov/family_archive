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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.FilterChip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.tv.R

/**
 * Folders / Recent / Photo frame / language above the grids; reached with ▲ from the first row of tiles.
 * A [guest] TV also shows a small, non-focusable "Guest" badge.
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
        FilterChip(selected = current == Section.Folders, onClick = { onSection(Section.Folders) }) { Text(stringResource(R.string.nav_folders)) }
        FilterChip(selected = current == Section.Recent, onClick = { onSection(Section.Recent) }) { Text(stringResource(R.string.nav_recent)) }
        FilterChip(selected = false, onClick = onPhotoFrame) { Text(stringResource(R.string.nav_photo_frame)) }
        LanguageChip()
        if (guest) {
            Text(
                stringResource(R.string.guest_badge),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}
