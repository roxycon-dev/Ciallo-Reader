package com.example.ui.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.example.data.BookTextSpan
import com.example.data.NovelTextProjection
import com.example.data.Highlight

internal class ReaderTextCoordinates(
    text: String, indent: Boolean, spans: List<BookTextSpan> = emptyList(),
    showRuby: Boolean = true, chineseConversion: Int = 0, checkActive: () -> Unit = {},
) {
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

/** User annotations are ink below each measured line, not a font-dependent decoration
 * through the last horizontal stroke. Keep EPUB's own underline semantics untouched. */
internal fun Modifier.readerMarkLines(
    marks: List<ReaderMark>, offset: Int, length: Int, layout: () -> TextLayoutResult?,
): Modifier {
    if (marks.none { it.underline && it.start < offset + length && it.end > offset }) return this
    return drawWithCache {
        val result = layout()
        val segments = buildList {
            if (result == null || result.layoutInput.text.length != length || length == 0) return@buildList
            for (mark in marks) {
                if (!mark.underline) continue
                val first = (mark.start - offset).coerceAtLeast(0)
                val last = (mark.end - offset).coerceAtMost(length)
                if (first >= last) continue
                for (line in result.getLineForOffset(first)..result.getLineForOffset(last - 1)) {
                    val start = maxOf(result.getLineStart(line), first)
                    val end = minOf(result.getLineEnd(line, visibleEnd = true), last)
                    if (start >= end) continue
                    val box = result.getPathForRange(start, end).getBounds()
                    if (box.isEmpty) continue
                    val baseline = result.getLineBaseline(line)
                    val y = minOf(result.getLineBottom(line) - 1f, baseline + 2.dp.toPx() +
                        (baseline - result.getLineTop(line)) * .08f)
                    add(Triple(mark.color.copy(alpha = .78f), Offset(box.left, y), Offset(box.right, y)))
                }
            }
        }
        val thickness = .85.dp.toPx().coerceAtLeast(1f)
        onDrawBehind {
            for ((color, a, b) in segments) drawLine(color, a, b, strokeWidth = thickness)
        }
    }
}
