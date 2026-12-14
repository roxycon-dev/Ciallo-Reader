package com.example.ui.theme

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.example.ui.feedback.LocalAppHaptics
import com.example.ui.feedback.rememberSystemHaptics
import com.example.ui.wenku.WenkuTokens as Paper

val LocalAppDarkTheme = staticCompositionLocalOf { false }

internal fun themeTextContrast(ink: Color, paper: Color): Float {
    val a = ink.luminance(); val b = paper.luminance()
    return (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
}

/** Light and dark ink cannot cross through the same grey as the surface. */
internal fun legibleThemeInk(light: Color, dark: Color, paper: Color, progress: Float): Color {
    val candidate = lerp(light, dark, progress)
    if (themeTextContrast(candidate, paper) >= 4.5f) return candidate
    val endpoint = if (themeTextContrast(light, paper) >= themeTextContrast(dark, paper)) light else dark
    if (themeTextContrast(endpoint, paper) >= 4.5f) return endpoint
    return if (themeTextContrast(Color.Black, paper) >= themeTextContrast(Color.White, paper)) Color.Black else Color.White
}

// Keep the persisted blue / violet / jade / rose / orange indices. Day accents carry
// white text; night accents also work as foreground ink on the raised charcoal panel.
val BasePrimaryColors = listOf(
    Color(0xFF1D4DB9), Color(0xFF682BB9), Color(0xFF046849), Color(0xFFAC175B), Color(0xFFAB410B)
)
val BaseSecondaryColors = listOf(
    Color(0xFF265DB3), Color(0xFF7343B5), Color(0xFF087454), Color(0xFFAC316B), Color(0xFFAA4E13)
)
internal val darkPrimaryColors = listOf(
    Color(0xFF83B8FF), Color(0xFFBCABFF), Color(0xFF4FD1A5), Color(0xFFFF9FCB), Color(0xFFFFB076)
)
internal val darkSecondaryColors = listOf(
    Color(0xFF9FC7FF), Color(0xFFCAB8FF), Color(0xFF83DCBD), Color(0xFFFFB5D6), Color(0xFFFFC392)
)

internal fun paperColorScheme(dark: Boolean, primaryIndex: Int, secondaryIndex: Int): ColorScheme {
    val day = BasePrimaryColors.getOrElse(primaryIndex) { BasePrimaryColors[2] }
    val night = darkPrimaryColors.getOrElse(primaryIndex) { darkPrimaryColors[2] }
    val primary = if (dark) night else day
    val accents = if (dark) darkSecondaryColors else BaseSecondaryColors
    val secondary = accents.getOrElse(secondaryIndex) { accents[2] }
    val gold = if (dark) ChampagneGold else BronzeGold
    val error = if (dark) Color(0xFFFFB4AA) else Color(0xFFAE2923)
    val surface = if (dark) Paper.PanelDark else Paper.PanelLight
    val ink = if (dark) Paper.InkDark else Paper.InkLight
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary, onPrimary = primary.onColor(),
        primaryContainer = lerp(surface, primary, if (dark) .20f else .14f), onPrimaryContainer = ink,
        secondary = secondary, onSecondary = secondary.onColor(),
        secondaryContainer = lerp(surface, secondary, if (dark) .15f else .10f), onSecondaryContainer = ink,
        tertiary = gold, onTertiary = gold.onColor(),
        tertiaryContainer = if (dark) Color(0xFF47381F) else Color(0xFFF9E8BD), onTertiaryContainer = ink,
        error = error, onError = error.onColor(),
        errorContainer = if (dark) Color(0xFF542522) else Color(0xFFFFDAD5), onErrorContainer = ink,
        inversePrimary = if (dark) day else night,
        inverseSurface = if (dark) Paper.PanelLight else Paper.PanelDark,
        inverseOnSurface = if (dark) Paper.InkLight else Paper.InkDark,
        scrim = Color.Black,
        background = if (dark) Paper.PaperDark else Paper.PaperLight, onBackground = ink,
        surface = surface, onSurface = ink, surfaceTint = Color.Transparent,
        surfaceVariant = if (dark) Paper.RaisedDark else Color(0xFFF0EDE5),
        onSurfaceVariant = if (dark) Paper.InkSecondaryDark else Paper.InkSecondaryLight,
        outline = if (dark) Paper.OutlineDark else Color(0xFF837E73),
        outlineVariant = if (dark) Color(0xFF4A4740) else Color(0xFFDAD5C9),
        surfaceDim = if (dark) Paper.PaperDark else Color(0xFFE0DCD2),
        surfaceBright = if (dark) Color(0xFF403D36) else Paper.MilkLight,
        surfaceContainerLowest = if (dark) Paper.PaperDark else Color(0xFFFFFEFA),
        surfaceContainerLow = if (dark) Color(0xFF1B1A17) else Color(0xFFFAF8F2),
        surfaceContainer = if (dark) surface else Color(0xFFF4F2EB),
        surfaceContainerHigh = if (dark) Paper.RaisedDark else Color(0xFFEDEAE2),
        surfaceContainerHighest = if (dark) Paper.RaisedHighDark else Color(0xFFE5E1D7)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    colorPrimaryIndex: Int = 2,
    colorSecondaryIndex: Int = 2,
    content: @Composable () -> Unit
) {
    val colorScheme = androidx.compose.runtime.remember(darkTheme, colorPrimaryIndex, colorSecondaryIndex) {
        paperColorScheme(darkTheme, colorPrimaryIndex, colorSecondaryIndex)
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography
    ) {
        // 2026-09-21：Android 滚动容器默认带“边缘发光”（overscroll glow），
        // iOS 的 UIScrollView 没有这个效果（它用回弹而非光晕），这是滚动时
        // 一眼能看出的安卓味来源。全局关掉后，长列表/书架的滚动观感明显接近 iOS。
        CompositionLocalProvider(
            LocalOverscrollConfiguration provides null,
            LocalAppDarkTheme provides darkTheme,
            LocalAppHaptics provides rememberSystemHaptics()
        ) {
            content()
        }
    }
}
