package com.example.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import com.example.data.BookTextSpan
import com.example.data.Chapter
import com.example.data.decodeBookSpans
import com.example.ui.reader.ReaderTextCoordinates
import com.example.ui.reader.layoutBookSpans
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class ReaderChapterLayout(
    val formatted: String,
    val chunks: List<String>,
    val coordinates: ReaderTextCoordinates,
    val spans: List<BookTextSpan>,
)

internal fun prepareChapterLayout(chapter: Chapter?, indent: Boolean, prefetch: Boolean,
    showRuby: Boolean = true, chineseConversion: Int = 0, checkActive: () -> Unit = {}): ReaderChapterLayout {
    val raw = chapter?.content.orEmpty()
    checkActive()
    val decoded = decodeBookSpans(chapter?.formatting)
    val coordinates = ReaderTextCoordinates(raw, indent, decoded,
        showRuby, chineseConversion, checkActive)
    val formatted = coordinates.formatted
    checkActive()
    val chunks = if (prefetch) emptyList() else chunkForScroll(formatted, cancellationCheck = checkActive)
    checkActive()
    return ReaderChapterLayout(formatted, chunks, coordinates,
        layoutBookSpans(chapter, indent, coordinates, decoded))
}

@Composable
internal fun rememberReaderLayout(chapter: Chapter?, indent: Boolean, prefetch: Boolean = false): ReaderChapterLayout? =
    key(chapter, indent, prefetch) {
        if (chapter == null || (!prefetch && chapter.content.length <= 8_192 &&
                chapter.formatting.orEmpty().length <= 4_096)) {
            remember { prepareChapterLayout(chapter, indent, prefetch) }
        } else {
            // New chapter/indent gets a fresh state, never a previous chapter's spans or chunks.
            produceState<ReaderChapterLayout?>(null) {
                value = withContext(Dispatchers.Default) {
                    val job = currentCoroutineContext()
                    prepareChapterLayout(chapter, indent, prefetch) { job.ensureActive() }
                }
            }.value
        }
    }
