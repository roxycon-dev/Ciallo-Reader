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

// Curated mineral-ink palette (persisted indices 0..4: 青岚 / 暮堇 / 松墨 / 胭脂 / 陶赭).
// Every day and night accent satisfies WCAG >= 6.9:1 contrast against its surface & on-ink.
val BasePrimaryColors = listOf(
    Color(0xFF234B72), // 青岚 Prussian Slate
    Color(0xFF563F82), // 暮堇 Dusk Iris
    Color(0xFF1F5A4C), // 松墨 Pine Celadon (default)
    Color(0xFF8B344D), // 胭脂 Venetian Rose
    Color(0xFF8F4724), // 陶赭 Kyoto Terracotta
)
val BaseSecondaryColors = listOf(
    Color(0xFF466B93),
    Color(0xFF725C9D),
    Color(0xFF3A7364),
    Color(0xFFA6526A),
    Color(0xFFAD6441),
)
internal val darkPrimaryColors = listOf(
    Color(0xFF8BB5E8), // 月岚 Moonlit Fjord
    Color(0xFFBFAEE8), // 烟堇 Twilight Lavender
    Color(0xFF78C7AE), // 玉松 Moonlit Celadon
    Color(0xFFE5A0B2), // 晚玫 Velvet Rose
    Color(0xFFE5AA83), // 砂琥 Sandstone Amber
)
internal val darkSecondaryColors = listOf(
    Color(0xFFA9C8F0),
    Color(0xFFD2C6F2),
    Color(0xFF9CD7C4),
    Color(0xFFF0BAC8),
    Color(0xFFF0C2A3),
)

internal fun paperColorScheme(dark: Boolean, primaryIndex: Int, secondaryIndex: Int): ColorScheme {
    val day = BasePrimaryColors.getOrElse(primaryIndex) { BasePrimaryColors[2] }
    val night = darkPrimaryColors.getOrElse(primaryIndex) { darkPrimaryColors[2] }
    val primary = if (dark) night else day
    val accents = if (dark) darkSecondaryColors else BaseSecondaryColors
    val secondary = accents.getOrElse(secondaryIndex) { accents[2] }
    val gold = if (dark) ChampagneGold else BronzeGold
    val error = if (dark) Color(0xFFE8928C) else Color(0xFFA8322E)
    val surface = if (dark) Paper.PanelDark else Paper.PanelLight
    val ink = if (dark) Paper.InkDark else Paper.InkLight
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary, onPrimary = primary.onColor(),
        primaryContainer = lerp(surface, primary, if (dark) .18f else .11f), onPrimaryContainer = ink,
        secondary = secondary, onSecondary = secondary.onColor(),
        secondaryContainer = lerp(surface, secondary, if (dark) .14f else .09f), onSecondaryContainer = ink,
        tertiary = gold, onTertiary = gold.onColor(),
        tertiaryContainer = if (dark) Color(0xFF3E311C) else Color(0xFFF6EBD1), onTertiaryContainer = ink,
        error = error, onError = error.onColor(),
        errorContainer = if (dark) Color(0xFF4A2220) else Color(0xFFFBE2DF), onErrorContainer = ink,
        inversePrimary = if (dark) day else night,
        inverseSurface = if (dark) Paper.PanelLight else Paper.PanelDark,
        inverseOnSurface = if (dark) Paper.InkLight else Paper.InkDark,
        scrim = Color.Black,
        background = if (dark) Paper.PaperDark else Paper.PaperLight, onBackground = ink,
        surface = surface, onSurface = ink, surfaceTint = Color.Transparent,
        surfaceVariant = if (dark) Paper.RaisedDark else Color(0xFFEFECE5),
        onSurfaceVariant = if (dark) Paper.InkSecondaryDark else Paper.InkSecondaryLight,
        outline = if (dark) Paper.OutlineDark else Color(0xFF888278),
        outlineVariant = if (dark) Color(0xFF34312B) else Color(0xFFE2DDD3),
        surfaceDim = if (dark) Paper.PaperDark else Color(0xFFE3DFD5),
        surfaceBright = if (dark) Color(0xFF393630) else Paper.MilkLight,
        surfaceContainerLowest = if (dark) Paper.PaperDark else Color(0xFFFFFEFC),
        surfaceContainerLow = if (dark) Color(0xFF171614) else Color(0xFFFAF8F3),
        surfaceContainer = if (dark) surface else Color(0xFFF4F1EA),
        surfaceContainerHigh = if (dark) Paper.RaisedDark else Color(0xFFEDEAE2),
        surfaceContainerHighest = if (dark) Paper.RaisedHighDark else Color(0xFFE5E1D8)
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
