package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.coverCloth

/** One Unicode code point, not the high half of a rare ideograph or a two-letter uppercase expansion. */
internal fun sourceSealLetter(name: String): String {
    val text = name.trim()
    if (text.isEmpty()) return "?"
    val codePoint = Character.toUpperCase(text.codePointAt(0))
    return if (codePoint in 0xd800..0xdfff || Character.isISOControl(codePoint)) "?"
    else String(Character.toChars(codePoint))
}

internal val SourceSealPaper = Color(0xFFF9F5EB)

/**
 * The key follows the source rather than a row index. Reordering/renaming a source
 * therefore keeps its cloth colour. The adjacent label already announces its full name.
 */
@Composable
fun SourceAvatar(
    sourceId: String,
    sourceName: String,
    size: Dp = 32.dp,
    modifier: Modifier = Modifier,
) {
    val cloth = remember(sourceId) { Color(coverCloth(sourceId)) }
    val letter = remember(sourceName) { sourceSealLetter(sourceName) }
    // A decorative initial is part of the seal, not a second line of scalable body text.
    val glyph = with(LocalDensity.current) { (size * .5f).toSp() }
    Box(
        modifier = modifier.size(size).clearAndSetSemantics {}.drawWithCache {
            val extent = this.size.minDimension
            val margin = minOf(1.5.dp.toPx(), extent * .084f)
            val frame = PaperCrystal.sealShape(extent.toDp())
                .createOutline(this.size, layoutDirection, this)
            val innerSize = Size((this.size.width - margin * 2).coerceAtLeast(0f),
                (this.size.height - margin * 2).coerceAtLeast(0f))
            val inner = PaperCrystal.sealShape(innerSize.minDimension.toDp())
                .createOutline(innerSize, layoutDirection, this)
            val edge = Stroke(width = .95.dp.toPx().coerceAtLeast(1f))
            val keyline = Stroke(width = .55.dp.toPx().coerceAtLeast(.75f))
            onDrawBehind {
                drawOutline(frame, cloth)
                drawOutline(frame, SourceSealPaper.copy(alpha = .38f), style = edge)
                translate(margin, margin) {
                    drawOutline(inner, SourceSealPaper.copy(alpha = .72f), style = keyline)
                }
            }
        },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = letter, color = SourceSealPaper, maxLines = 1, softWrap = false,
            style = TextStyle(
                fontFamily = AppFonts.Serif, fontWeight = FontWeight.Bold, fontSize = glyph,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            )
        )
    }
}
