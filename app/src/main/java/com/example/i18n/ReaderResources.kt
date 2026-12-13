package com.example.i18n

import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import java.util.Locale

/**
 * Platform locale dispatch can trail an in-app change. Never mix two languages
 * while the system is recreating the activity or on pre-33 in-app switches.
 * Do not replace LocalContext: window/reader code still needs its real Activity.
 */
@Composable
private fun pendingReaderResources(): Resources? {
    val language = AppLocale.language
    val config = LocalConfiguration.current
    if (config.locales[0].language == language.tag) return null
    val context = LocalContext.current
    return remember(context, config, language) {
        context.createConfigurationContext(Configuration(config).apply {
            setLocale(Locale.forLanguageTag(language.tag))
        }).resources
    }
}

@Composable
internal fun readerStringResource(@StringRes id: Int, vararg args: Any): String {
    val pending = pendingReaderResources()
    return if (pending == null) stringResource(id, *args) else pending.getString(id, *args)
}

@Composable
internal fun readerPluralResource(@PluralsRes id: Int, count: Int, vararg args: Any): String {
    val pending = pendingReaderResources()
    return if (pending == null) pluralStringResource(id, count, *args)
    else pending.getQuantityString(id, count, *args)
}
