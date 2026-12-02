package com.familyarchive.core.i18n

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

/** UI language chosen in the app; [SYSTEM] follows the device settings. */
enum class AppLanguage(val tag: String?) {
    SYSTEM(null), EN("en"), RU("ru");

    companion object {
        private const val PREFS = "app_language"
        private const val KEY = "language"

        fun get(context: Context): AppLanguage {
            val tag = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            return entries.firstOrNull { it.tag == tag } ?: SYSTEM
        }

        fun set(context: Context, language: AppLanguage) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language.tag).commit()
        }
    }
}

/**
 * This context with the chosen [AppLanguage] applied. Use in `attachBaseContext` of activities and services,
 * and for strings shown outside them (notifications).
 */
fun Context.localized(): Context {
    val tag = AppLanguage.get(this).tag
    val locale = tag?.let(Locale::forLanguageTag) ?: Resources.getSystem().configuration.locales[0]
    Locale.setDefault(locale) // dates and numbers follow the UI language
    if (tag == null) return this
    val config = Configuration(resources.configuration).apply { setLocales(LocaleList(locale)) }
    return createConfigurationContext(config)
}

/** Saves [language] and restarts this screen in it. */
fun Activity.switchLanguage(language: AppLanguage) {
    if (AppLanguage.get(this) == language) return
    AppLanguage.set(this, language)
    recreate()
}
