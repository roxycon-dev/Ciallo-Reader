package com.example.ui.reader

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Paragraph
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import com.example.data.BookTextSpan
import com.example.ui.reader.NovelInlineImages.InlineBlock

/** A delimiter belongs to the previous block's *source* range. It never creates a glyph
 * line. Image tokens remain atomic, including in a run of adjacent illustrations. */
internal data class ReaderParagraphBlock(
    val text: String, val offset: Int, val end: Int, val image: InlineBlock.Image? = null,
)

internal fun readerParagraphBlocks(
    input: String, origin: Int, width: Float, imageLimit: Float, density: Float,
    checkActive: () -> Unit = {},
): List<ReaderParagraphBlock> {
    val blocks = ArrayList<ReaderParagraphBlock>()
    var position = 0
    for (part in NovelInlineImages.splitIntoBlocks(input, width, imageLimit, density)) {
        checkActive()
        when (part) {
            is InlineBlock.Image -> blocks.add(ReaderParagraphBlock("", origin + position,
                origin + position + part.raw.length, part))
            is InlineBlock.Text -> {
                var from = 0
                val text = part.text
                while (from < text.length) {
                    checkActive()
                    var to = from
                    while (to < text.length && text[to] != '\r' && text[to] != '\n') to++
                    var end = to
                    while (end < text.length && (text[end] == '\r' || text[end] == '\n')) end++
                    if (to > from) {
                        blocks.add(ReaderParagraphBlock(text.substring(from, to), origin + position + from,
                            origin + position + end))
                    } else if (blocks.isNotEmpty()) {
                        blocks[blocks.lastIndex] = blocks.last().copy(end = origin + position + end)
                    }
                    from = end
                }
            }
        }
        position += part.raw.length
    }
    return blocks
}

internal fun readerParagraphGap(
    previousImage: Boolean, image: Boolean, afterDelimiter: Boolean, gapPx: Int, imageGapPx: Int,
): Int = when {
    previousImage || image -> imageGapPx
    afterDelimiter -> gapPx
    else -> 0 // A bounded continuation of one pathological, unbroken paragraph.
}

internal fun readerParagraphStyle(
    body: TextStyle, spans: List<BookTextSpan>, offset: Int, length: Int,
): TextStyle {
    val paragraph = bookParagraphStyle(spans, offset, length) ?: return body
    return body.merge(paragraph)
}

internal fun readerParagraphText(
    text: String, style: TextStyle, spans: List<BookTextSpan>, offset: Int, cjkLatinAutoSpace: Boolean,
): AnnotatedString = buildAnnotatedString {
    append(text)
    if (spans.isNotEmpty()) addBookSpans(spans, offset, text.length, style.color)
    addReaderMicroSpacing(text, style, cjkLatinAutoSpace)
}

/** The same layout inputs are used by BasicText, the pagination worker and the lazy rail.
 * In particular quote indentation, language shaping and micro-spacing are not paint-only. */
internal fun measureReaderParagraph(
    text: String, offset: Int, spans: List<BookTextSpan>, body: TextStyle, width: Int,
    density: Density, resolver: FontFamily.Resolver, cjkLatinAutoSpace: Boolean,
): Paragraph {
    val style = readerParagraphStyle(body, spans, offset, text.length)
    val annotated = readerParagraphText(text, style, spans, offset, cjkLatinAutoSpace)
    return Paragraph(
        text = text, style = style, constraints = Constraints(maxWidth = width.coerceAtLeast(1)),
        spanStyles = annotated.spanStyles, density = density, fontFamilyResolver = resolver,
    )
}
