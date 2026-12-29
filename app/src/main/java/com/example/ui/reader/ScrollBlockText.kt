package com.example.ui.reader

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.buildAnnotatedString
import com.example.data.BookTextSpan
import com.example.data.SpokenParagraph

/** Cache only this block. A spoken paragraph moving elsewhere does not rebuild it. */
@Composable
internal fun rememberScrollBlockText(
    text: String,
    offset: Int,
    spans: List<BookTextSpan>,
    marks: List<ReaderMark>,
    spoken: SpokenParagraph?,
    spokenColor: Color,
    query: String?,
    searchStyle: SpanStyle,
    body: TextStyle? = null, gap: TextUnit = TextUnit.Unspecified, autoSpace: Boolean = true,
): AnnotatedString {
    val term = query?.takeIf { it.isNotEmpty() }
    val localStyle = if (term == null) null else searchStyle
    return remember(text, offset, spans, marks, term, localStyle, body, gap, autoSpace) {
        if (body == null && spans.isEmpty() && marks.isEmpty() && term == null) {
            AnnotatedString(text)
        } else buildAnnotatedString {
            if (body == null) {
                append(text)
                if (spans.isNotEmpty()) addBookSpans(spans, offset, text.length)
            } else append(scrollParagraphText(text, offset, spans, body, gap, autoSpace))
            // The real reader paints ink once, after shaping. The plain-string helper
            // has no layout or draw modifier and retains its attributed representation.
            if (body == null && marks.isNotEmpty()) addReaderMarks(marks, offset, text.length)
            // Empty queries must never enter indexOf(query, at + query.length).
            if (term != null && localStyle != null) {
                var at = text.indexOf(term, ignoreCase = true)
                while (at >= 0) {
                    addStyle(localStyle, at, at + term.length)
                    at = text.indexOf(term, at + term.length, ignoreCase = true)
                }
            }
        }
    }
}

/**
 * One bounded selection surface per lazy row, not one per paragraph. Each paragraph is
 * shaped independently, just like the paged renderer. Replace only the existing separator
 * in the layout with a one-unit, zero-width paragraph of the specified height. The original
 * string (including actual newlines) is retained for offsets, copying and speech. At 0dp
 * the separator is folded onto the preceding paragraph, creating no extra blank line.
 */
internal fun scrollParagraphText(
    text: String, offset: Int, spans: List<BookTextSpan>, body: TextStyle, gap: TextUnit, autoSpace: Boolean,
): AnnotatedString = buildAnnotatedString {
    val separate = gap != TextUnit.Unspecified && gap.value > 0f
    var start = 0
    while (start < text.length) {
        val end = text.indexOf('\n', start).takeIf { it >= 0 } ?: text.length
        val paragraph = text.substring(start, end)
        val run = bookParagraphStyle(spans, offset + start, paragraph.length) ?: ParagraphStyle()
        append(readerParagraphText(paragraph, body, spans, offset + start, autoSpace))
        if (!separate && end < text.length) append('\u200B')
        if (length > start) addStyle(run, start, length)
        if (separate && end < text.length) {
            append('\u200B')
            addStyle(SpanStyle(fontSize = .1.sp), end, end + 1)
            addStyle(ParagraphStyle(lineHeight = gap, lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.None,
            )), end, end + 1)
        }
        start = end + 1
    }
}

@Composable
internal fun ScrollBlockText(
    text: String, offset: Int, spans: List<BookTextSpan>, marks: List<ReaderMark>, query: String?,
    searchStyle: SpanStyle, body: TextStyle, gap: TextUnit, autoSpace: Boolean,
    modifier: Modifier = Modifier, onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    commentDecor: CommentDecor? = null, ink: CommentInk? = null, textLeft: Float = 0f,
    rightPadding: Float = textLeft, gapBelow: Float = 0f, overlay: ReaderCommentOverlay? = null,
    hitKey: Any = Unit, interactive: Boolean = false,
) {
    if (commentDecor == null && onTextLayout == null && spans.isEmpty() && marks.isEmpty() &&
        query.isNullOrEmpty() && gap == TextUnit.Unspecified && !autoSpace && '\n' !in text) {
        BasicText(text, modifier, style = body)
        return
    }
    var layout by remember(text, offset, body) { mutableStateOf<TextLayoutResult?>(null) }
    val annotated = rememberScrollBlockText(text, offset, spans, marks, null, Color.Unspecified, query,
        searchStyle, body, gap, autoSpace)
    val painted = if (ink != null && commentDecor != null) {
        Modifier.commentDecor(layout, commentDecor, ink,
            clipHeight = (layout?.size?.height ?: 0) + gapBelow, textLeft = textLeft,
            rightPadding = rightPadding, gapBelow = gapBelow, overlay = overlay,
            hitKey = hitKey, interactive = interactive)
    } else Modifier
    BasicText(annotated, painted.then(modifier), style = body, onTextLayout = {
        if (commentDecor != null) layout = it
        onTextLayout?.invoke(it)
    })
}
