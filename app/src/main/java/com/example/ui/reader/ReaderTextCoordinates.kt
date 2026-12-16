package com.example.ui.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.example.data.BookTextSpan
import com.example.data.NovelTextProjection
import com.example.data.Highlight

internal class ReaderTextCoordinates(
    text: String, indent: Boolean, spans: List<BookTextSpan> = emptyList(),
    showRuby: Boolean = true, chineseConversion: Int = 0, checkActive: () -> Unit = {},
) {
    val rawLength = text.length
    private val projection = NovelTextProjection(text, indent, spans, showRuby, checkActive)
    val formatted = if (chineseConversion == 0) projection.formatted
        else convertReaderChinese(projection.formatted, chineseConversion)
            .takeIf { it.length == projection.formatted.length } ?: projection.formatted
    fun display(raw: Int, includeIndent: Boolean = true) = projection.display(raw, includeIndent)
    fun raw(display: Int, endExclusive: Boolean = false) = projection.raw(display, endExclusive)
    fun legacyOffset(display: Int) = projection.legacyOffset(display)
    fun fromLegacy(offset: Int) = projection.fromLegacy(offset)
}

internal fun Highlight.toReaderMark(content: String, coordinates: ReaderTextCoordinates): ReaderMark? {
    if (selectedText.isBlank()) return null
    val start = startOffset
    val end = endOffset
    val selected = if (start != null && end != null && start >= 0 && end in (start + 1)..content.length &&
        content.substring(start, end) == selectedText) {
        start to end
    } else {
        val found = content.indexOf(selectedText)
        if (found < 0 || content.indexOf(selectedText, found + 1) >= 0) return null
        found to (found + selectedText.length)
    }
    val color = runCatching { Color(android.graphics.Color.parseColor(colorHex)) }.getOrDefault(Color(0xff71ccba))
    return ReaderMark(coordinates.display(selected.first), coordinates.display(selected.second, includeIndent = false),
        markStyle == "underline", color).takeIf { it.start < it.end }
}

internal fun AnnotatedString.Builder.addReaderMarks(marks: List<ReaderMark>, offset: Int, length: Int) {
    for (mark in marks) {
        val start = (mark.start - offset).coerceAtLeast(0)
        val end = (mark.end - offset).coerceAtMost(length)
        if (start >= end) continue
        if (!mark.underline) addStyle(SpanStyle(background = mark.color.copy(alpha = .30f)), start, end)
    }
}

/** Draw ink after shaping so it cannot change line metrics or obscure the text. A single
 * fill per colour means overlapping marks of that colour never stack translucent rectangles. */
internal fun Modifier.readerMarkLines(
    marks: List<ReaderMark>, offset: Int, length: Int,
    placement: SelectionPlacement? = null, layout: () -> TextLayoutResult?,
): Modifier {
    if (marks.none { it.start < offset + length && it.end > offset }) return this
    return drawWithCache {
        val result = layout()
        val bands = mutableMapOf<Color, Path>()
        val strokes = mutableSetOf<Triple<Color, Offset, Offset>>()
        val trace = placement?.trace
        val active = placement?.let { it.observer?.rangeIn(it) }
        if (result != null && result.layoutInput.text.length == length) {
            for (mark in marks) {
                val first = (mark.start - offset).coerceAtLeast(0)
                val last = (mark.end - offset).coerceAtMost(length)
                if (first >= last) continue
                // Until the pen has reached the end, do not flash a second, already
                // finished line behind it when Room publishes its new row.
                if (mark.underline && trace != null && trace.range.min == first && trace.range.max == last) continue
                // Live selection replaces saved highlighter ink beneath the same glyphs;
                // in particular, extending an existing selection must not darken half a line.
                val lines = if (mark.underline || active == null || active.min >= last || active.max <= first) {
                    readerGlyphLines(result, first, last)
                } else {
                    readerGlyphLines(result, first, active.min) + readerGlyphLines(result, active.max, last)
                }
                for (line in lines) {
                    if (mark.underline) {
                        val y = line.underlineY(density)
                        strokes.add(Triple(mark.color.copy(alpha = .78f), Offset(line.bounds.left, y),
                            Offset(line.bounds.right, y)))
                    } else {
                        bands.getOrPut(mark.color.copy(alpha = .30f)) { Path() }.addMarkerBand(line.bounds, density)
                    }
                }
            }
        }
        val thickness = .95.dp.toPx().coerceAtLeast(1f)
        onDrawBehind {
            for ((color, path) in bands) drawPath(path, color)
            for ((color, a, b) in strokes) drawLine(color, a, b, strokeWidth = thickness, cap = StrokeCap.Round)
        }
    }
}
