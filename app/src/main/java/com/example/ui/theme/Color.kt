package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance

// Semantic accents follow the active paper theme.
val MintPrimary: Color
    @Composable
    get() = MaterialTheme.colorScheme.primary

val MintSecondary: Color
    @Composable
    get() = MaterialTheme.colorScheme.secondary

internal val BronzeGold = Color(0xFF8A5E1A)
internal val ChampagneGold = Color(0xFFDFBE7A)

val MintGold: Color
    @Composable
    get() = MaterialTheme.colorScheme.tertiary

/** Reader paper can be light, dark or custom independently of the app theme. */
internal fun goldOnPaper(paper: Color): Color {
    val bronze = themeTextContrast(BronzeGold, paper)
    val champagne = themeTextContrast(ChampagneGold, paper)
    return when {
        champagne > bronze && champagne >= 3f -> ChampagneGold
        bronze >= 3f -> BronzeGold
        else -> paper.onColor()
    }
}

val DarkCharcoal = Color(0xFF1A1916)
val MediumGray = Color(0xFF6A655D)
val DividerGray = Color(0xFFE2DDD3)
val LightBg = Color(0xFFFFFFFF) // Pure white background
val PureWhite = Color(0xFFFFFFFF)

// Reader presets
val SepiaBg = Color(0xFFFBF0D9)
val SepiaText = Color(0xFF5F4B32)

val EyeGreenBg = Color(0xFFE8F5E9)
val EyeGreenText = Color(0xFF1B5E20)

val NightBg = Color(0xFF18191C)
val NightText = Color(0xFFD4D4D4)

val OledBg = Color(0xFF000000)
val OledText = Color(0xFFE0E0E0)

/**
 * 实时取“与背景对比的文字/图标色”（WCAG 相对亮度法，底部 Tab 栏同款算法）。
 * 先保证正文 4.5:1。中灰附近，近黑不足以满足对比时使用纯黑。
 */
fun Color.onColor(): Color {
    val charcoal = Color(0xFF1A1916)
    if (themeTextContrast(charcoal, this) >= 4.5f) return charcoal
    return if (themeTextContrast(Color.Black, this) > themeTextContrast(Color.White, this))
        Color.Black else Color.White
}

/**
 * 玻璃容器（GlassCard）上的标题色：按"壁纸透过玻璃后的有效亮度"实时取对比色。
 * 有效亮度 = 背景亮度×30%（玻璃透出部分）+ 主题表面亮度×70%（玻璃着色部分）。
 * 深色壁纸上白字、浅色壁纸上深字，与主题明暗无关——修复此前只看主题不看壁纸的问题。
 */
@Composable
fun glassTitleColor(): Color {
    val bgTone = com.example.ui.LocalBackgroundTone.current
    val surfaceLum = MaterialTheme.colorScheme.surface.luminance()
    val effective = bgTone * 0.30f + surfaceLum * 0.70f
    return if (effective > 0.4f) Color(0xFF1A1916) else Color(0xFFF2EFE8)
}
