package com.example.ui.reader

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.example.data.PreferencesManager
import com.example.ui.design.ReadingPalette
import com.example.ui.theme.LocalAppDarkTheme
import com.example.ui.theme.paperColorScheme

internal fun readerPaperColors(theme: Int): Pair<Color, Color> = when (theme) {
    1 -> NovelWarmWhite to ReadingPalette.NovelDarkSurface
    2 -> ReadingPalette.NovelPaperSurface to ReadingPalette.NovelPaperInk
    3 -> ReadingPalette.NovelDarkSurface to ReadingPalette.NovelDarkInk
    4 -> ReadingPalette.NovelGreenSurface to ReadingPalette.NovelGreenInk
    5 -> Color.Black to ReadingPalette.NovelNeutralInk
    else -> Color.White to ReadingPalette.NovelDarkSurface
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
    val night = theme == 3 || theme == 5
    val primary = remember(prefs) { prefs.colorPrimaryIndex }
    val secondary = remember(prefs) { prefs.colorSecondaryIndex }
    val (paper, ink) = remember(theme) { readerPaperColors(theme) }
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
