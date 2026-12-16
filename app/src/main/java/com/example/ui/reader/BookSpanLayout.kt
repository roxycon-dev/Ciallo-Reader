package com.example.ui.reader

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.example.data.BookTextSpan
import com.example.data.BookTextStyle
import com.example.data.Chapter
import com.example.data.decodeBookSpans
import com.example.data.spansIn

internal fun layoutBookSpans(
    chapter: Chapter?, indent: Boolean, prepared: ReaderTextCoordinates? = null,
    decodedSpans: List<BookTextSpan> = decodeBookSpans(chapter?.formatting),
): List<BookTextSpan> {
    val spans = decodedSpans
    val text = chapter?.content.orEmpty()
    if (spans.isEmpty()) return spans
    val coordinates = prepared ?: ReaderTextCoordinates(text, indent, spans)
    return spans.mapNotNull { span ->
        if (span.start >= text.length) return@mapNotNull null
        val start = coordinates.display(span.start)
        val end = coordinates.display(span.end.coerceAtMost(text.length), includeIndent = false)
        if (end > start) span.copy(start = start, end = end) else null
    }
}

internal fun bookSpanRanges(
    spans: List<BookTextSpan>, offset: Int, length: Int, color: Color = Color.Unspecified,
): List<AnnotatedString.Range<SpanStyle>> = spansIn(spans, offset, offset + length).map { span ->
    AnnotatedString.Range(bookSpanStyle(span.style, color), maxOf(span.start - offset, 0), minOf(span.end - offset, length))
}.filter { it.start < it.end }.toList()

internal fun AnnotatedString.Builder.addBookSpans(
    spans: List<BookTextSpan>, offset: Int, length: Int, color: Color = Color.Unspecified,
) {
    for (range in bookSpanRanges(spans, offset, length, color)) addStyle(range.item, range.start, range.end)
}

// Paragraph attributes survive nested inline styles and page splits. Both the measuring
// paragraph and the visible text use this style; indent never alters source coordinates.
internal fun bookParagraphStyle(spans: List<BookTextSpan>, offset: Int, length: Int): ParagraphStyle? {
    if (length <= 0 || spans.isEmpty()) return null
    val flags = spansIn(spans, offset, offset + length).firstOrNull {
        it.style and (BookTextStyle.Alignment or BookTextStyle.Quote) != 0
    }?.style ?: return null
    return ParagraphStyle(
        textAlign = when {
            flags and BookTextStyle.AlignCenter != 0 -> TextAlign.Center
            flags and BookTextStyle.AlignEnd != 0 -> TextAlign.End
            else -> TextAlign.Unspecified
        },
        textIndent = if (flags and BookTextStyle.Quote != 0) TextIndent(1.em, 1.em) else TextIndent.None,
    )
}

internal fun Modifier.readerQuoteRule(
    spans: List<BookTextSpan>, offset: Int, length: Int, color: Color,
): Modifier {
    if (length <= 0 || spans.isEmpty() || color == Color.Unspecified ||
        spansIn(spans, offset, offset + length).none { it.style and BookTextStyle.Quote != 0 }) return this
    return drawBehind {
        val x = 2.dp.toPx()
        drawLine(color.copy(alpha = color.alpha * .26f), Offset(x, 0f), Offset(x, size.height), strokeWidth = x)
    }
}

private fun bookSpanStyle(flags: Int, color: Color): SpanStyle = with(BookTextStyle) {
    fun has(flag: Int) = flags and flag != 0
    val decoration = buildList {
        if (has(Underline)) add(TextDecoration.Underline)
        if (has(Strike)) add(TextDecoration.LineThrough)
    }
    SpanStyle(
        fontWeight = FontWeight.Bold.takeIf { has(Bold) },
        color = if (has(Quote) && color != Color.Unspecified) color.copy(alpha = color.alpha * .78f) else Color.Unspecified,
        fontStyle = FontStyle.Italic.takeIf { has(Italic) && !has(Quote) },
        fontFamily = when {
            has(Code) || has(Table) -> FontFamily.Monospace
            has(Quote) -> FontFamily.Serif
            else -> null
        },
        fontSize = when {
            has(Heading) -> 1.18.em
            has(Super) || has(Sub) || has(Ruby) -> .75.em
            has(Quote) -> .94.em
            else -> TextUnit.Unspecified
        },
        baselineShift = when {
            has(Super) -> BaselineShift.Superscript
            has(Sub) -> BaselineShift.Subscript
            else -> null
        },
        textDecoration = if (decoration.isEmpty()) null else TextDecoration.combine(decoration)
    )
}
