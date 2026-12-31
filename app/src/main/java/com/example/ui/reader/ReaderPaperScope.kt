package com.example.ui.reader

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.example.data.PreferencesManager
import com.example.data.READER_THEME_FOLLOW_APP
import com.example.ui.design.ReadingPalette
import com.example.ui.theme.LocalAppDarkTheme
import com.example.ui.theme.paperColorScheme

internal fun resolveReaderPaper(theme: Int, dark: Boolean): Int =
    if (theme == READER_THEME_FOLLOW_APP) (if (dark) 3 else 1) else theme

internal fun isDarkReaderTheme(theme: Int, customBg: Color? = null): Boolean = when (theme) {
    3, 5, 7 -> true
    9 -> (customBg?.luminance() ?: 1f) < 0.25f
    else -> false
}

internal fun readerPaperColors(
    theme: Int,
    customBg: Int = 0xFFEFE6D5.toInt(),
    customInk: Int = 0xFF352A1E.toInt(),
): Pair<Color, Color> = when (theme) {
    1 -> NovelWarmWhite to ReadingPalette.NovelWarmInk
    2 -> ReadingPalette.NovelPaperSurface to ReadingPalette.NovelPaperInk
    3 -> ReadingPalette.NovelDarkSurface to ReadingPalette.NovelDarkInk
    4 -> ReadingPalette.NovelGreenSurface to ReadingPalette.NovelGreenInk
    5 -> Color.Black to ReadingPalette.NovelNeutralInk
    6 -> ReadingPalette.NovelMistSurface to ReadingPalette.NovelMistInk
    7 -> ReadingPalette.NovelIndigoSurface to ReadingPalette.NovelIndigoInk
    8 -> ReadingPalette.NovelSmoothSurface to ReadingPalette.NovelSmoothInk
    9 -> Color(customBg) to Color(customInk)
    else -> Color.White to ReadingPalette.NovelWarmInk
}

/**
 * The sheet window inherits this scope before its first composition. wenkuColors()
 * reads LocalAppDarkTheme, whereas fields, chips and selections consume the two
 * other locals. Never temporarily mutate the app's global theme or sample a layer
 * from a selection drawn into that same layer.
 */
@Composable
internal fun ReaderPaperScope(
    theme: Int, prefs: PreferencesManager, content: @Composable () -> Unit,
) {
    val paperTheme = resolveReaderPaper(theme, LocalAppDarkTheme.current)
    val customBg = remember(prefs.customBgColor) { prefs.customBgColor }
    val customInk = remember(prefs.customTextColor) { prefs.customTextColor }
    val night = isDarkReaderTheme(paperTheme, Color(customBg))
    val primary = remember(prefs) { prefs.colorPrimaryIndex }
    val secondary = remember(prefs) { prefs.colorSecondaryIndex }
    val (paper, ink) = remember(paperTheme, customBg, customInk) { readerPaperColors(paperTheme, customBg, customInk) }
    val scheme = remember(paper, ink, night, primary, secondary) {
        val base = paperColorScheme(night, primary, secondary)
        base.copy(
            background = paper, onBackground = ink,
            surface = lerp(paper, base.surface, .45f), onSurface = ink,
        )
    }
    val glass = remember(paper, ink) { ReadingGlassStyle(tint = paper, ink = ink) }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalAppDarkTheme provides night,
            LocalReadingGlass provides glass,
            LocalContentColor provides ink,
            content = content,
        )
    }
}
