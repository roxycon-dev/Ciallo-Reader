package com.example.ui.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppFonts
import kotlin.math.ceil

// Keep the same measure for the fallback layout, the visible page and its cylinder replica.
internal val ReaderColumnWidth = 648.dp

/** Android 14+ can scale sp non-linearly. Keep actual baselines safely apart in pixels. */
internal fun minimumReaderLineHeight(size: Float, density: Density): Float = with(density) {
    val physical = (size.sp.toPx() * 1.25f).toSp().value
    maxOf(20f, ceil(maxOf(physical, size * 1.25f) - .0001f))
}

internal fun readerBodyStyle(
    base: TextStyle, family: FontFamily, size: Float, leading: Float, ink: Color,
    darkPaper: Boolean, sdk: Int,
): TextStyle {
    val serif = family == AppFonts.ReadingSerif
    val bundled = family == AppFonts.ReadingSansSerif || serif
    return base.copy(
        fontSize = size.sp,
        lineHeight = leading.sp,
        fontFamily = family,
        // Explicit 0sp, also on API 35. A negative UI tracking value affects justification.
        letterSpacing = 0.sp,
        textAlign = TextAlign.Justify,
        lineBreak = LineBreak.Paragraph,
        // Only the variable Noto Serif file has the contextual half-width GPOS lookup.
        fontFeatureSettings = if (serif && sdk >= 26) "'chws' 1" else null,
        fontWeight = if (darkPaper && bundled && sdk >= 26) FontWeight(365) else FontWeight.Normal,
        color = ink.copy(alpha = .92f),
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
}

/** A whole number of measured baseline steps. The header never steals reserved body lines. */
internal fun gridReserve(pixels: Int, step: Int): Int {
    val pitch = step.coerceAtLeast(1).toLong()
    return (((pixels.coerceAtLeast(0) + pitch - 1L) / pitch) * pitch)
        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}
