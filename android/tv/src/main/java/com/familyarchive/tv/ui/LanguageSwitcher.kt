@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.tv.material3.FilterChip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.familyarchive.core.i18n.AppLanguage
import com.familyarchive.core.i18n.switchLanguage
import com.familyarchive.tv.R

/** "System" in the UI language; the others always in their own language, so they can be found in any. */
@Composable
private fun AppLanguage.label(): String = when (this) {
    AppLanguage.SYSTEM -> stringResource(R.string.language_system)
    AppLanguage.EN -> stringResource(R.string.language_english)
    AppLanguage.RU -> stringResource(R.string.language_russian)
}

/**
 * A chip showing the current UI language; OK opens a list of languages with the current one focused.
 * Choosing another saves it and recreates the activity; Back closes the list and returns focus to the chip.
 */
@Composable
fun LanguageChip(modifier: Modifier = Modifier) {
    val activity = LocalContext.current as Activity
    val current = remember(activity) { AppLanguage.get(activity) }
    var open by rememberSaveable { mutableStateOf(false) }
    var restoreFocus by remember { mutableStateOf(false) }
    val chipFocus = remember { FocusRequester() }
    FilterChip(selected = false, onClick = { open = true }, modifier = modifier.focusRequester(chipFocus)) {
        Text(stringResource(R.string.language_chip, current.label()))
    }
    if (open) {
        LanguageDialog(
            current,
            onSelect = { language ->
                open = false
                restoreFocus = true
                activity.switchLanguage(language)
            },
            onDismiss = {
                open = false
                restoreFocus = true
            },
        )
    }
    if (restoreFocus) {
        LaunchedEffect(Unit) {
            chipFocus.requestFocus()
            restoreFocus = false
        }
    }
}

@Composable
private fun LanguageDialog(current: AppLanguage, onSelect: (AppLanguage) -> Unit, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(360.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.language_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AppLanguage.entries.forEach { language ->
                val itemModifier = Modifier.width(296.dp).let { if (language == current) it.focusRequester(focus) else it }
                if (language == current) {
                    Button(onClick = { onSelect(language) }, modifier = itemModifier) { Text(language.label()) }
                } else {
                    OutlinedButton(onClick = { onSelect(language) }, modifier = itemModifier) { Text(language.label()) }
                }
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
