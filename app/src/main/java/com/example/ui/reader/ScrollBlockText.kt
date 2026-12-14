package com.example.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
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
): AnnotatedString {
    val localSpeech = spoken?.takeIf { it.start < offset + text.length && it.end > offset }
    val localColor = if (localSpeech == null) Color.Unspecified else spokenColor
    val term = query?.takeIf { it.isNotEmpty() }
    val localStyle = if (term == null) null else searchStyle
    return remember(text, offset, spans, marks, localSpeech, localColor, term, localStyle) {
        if (spans.isEmpty() && marks.isEmpty() && localSpeech == null && term == null) {
            AnnotatedString(text)
        } else buildAnnotatedString {
            append(text)
            if (spans.isNotEmpty()) addBookSpans(spans, offset, text.length)
            if (marks.isNotEmpty()) addReaderMarks(marks, offset, text.length)
            if (localSpeech != null) addListeningHighlight(localSpeech, offset, text.length, localColor)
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
