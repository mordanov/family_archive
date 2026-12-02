package com.familyarchive.uploader.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.familyarchive.core.i18n.AppLanguage
import com.familyarchive.core.i18n.switchLanguage
import com.familyarchive.uploader.R

/** "Language" with System / English / Русский chips; picking one restarts the screen in it. */
@Composable
fun LanguagePicker() {
    val context = LocalContext.current
    val current = remember { AppLanguage.get(context) }
    Column {
        Text(stringResource(R.string.language))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppLanguage.entries.forEach { lang ->
                FilterChip(
                    selected = lang == current,
                    onClick = { context.findActivity()?.switchLanguage(lang) },
                    label = { Text(stringResource(lang.label())) },
                )
            }
        }
    }
}

private fun AppLanguage.label(): Int = when (this) {
    AppLanguage.SYSTEM -> R.string.language_system
    AppLanguage.EN -> R.string.language_english
    AppLanguage.RU -> R.string.language_russian
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
