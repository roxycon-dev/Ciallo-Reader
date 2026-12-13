package com.example.i18n

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import com.example.data.PreferencesManager
import java.util.Locale

/** Respect an explicit per-app language selected in Android settings on API 33+. */
internal fun syncReaderLanguage(context: Context, requested: AppLanguage? = null) {
    val prefs = PreferencesManager(context)
    val manager = if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java) else null
    val platform = if (Build.VERSION.SDK_INT >= 33) manager?.applicationLocales?.get(0) else null
    val language = requested ?: AppLanguage.of(platform?.language ?: prefs.appLanguage)
    val locale = Locale.forLanguageTag(language.tag)
    if (prefs.appLanguage != language.tag) prefs.appLanguage = language.tag
    AppLocale.language = language
    if (Build.VERSION.SDK_INT >= 33 && manager != null) {
        if (platform?.language != language.tag &&
            (requested != null || context.resources.configuration.locales[0].language != language.tag)) {
            manager.applicationLocales = LocaleList(locale)
        }
    } else if (context.resources.configuration.locales[0].language != language.tag) {
        val config = android.content.res.Configuration(context.resources.configuration)
        config.setLocale(locale)
        @Suppress("DEPRECATION")
        context.resources.updateConfiguration(config, context.resources.displayMetrics)
    }
    if (Locale.getDefault().language != language.tag) Locale.setDefault(locale)
}
