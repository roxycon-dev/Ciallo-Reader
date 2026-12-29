package com.example.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.ListeningChapter
import com.example.data.ListeningState
import kotlinx.coroutines.flow.StateFlow

internal data class ReaderPlayback(
    val chapter: ListeningChapter? = null,
    val paragraph: Int = -1,
    val activeParagraph: Int = -1,
    val chunkStart: Int = 0,
    val chunkEnd: Int = 0,
    val highlightStart: Int = 0,
    val highlightEnd: Int = 0,
    val playing: Boolean = false,
    val preparing: Boolean = false,
    val completion: Long = 0,
) {
    val sentenceStart: Int get() = chunkStart
    val sentenceEnd: Int get() = chunkEnd

    val highlightRange: Pair<Int, Int>
        get() = if (highlightEnd > highlightStart && highlightStart >= chunkStart && highlightEnd <= chunkEnd)
            highlightStart to highlightEnd else chunkStart to chunkEnd
}

/** Paragraph/sentence changes invalidate a visible highlight only; timers and voice/error
 * feedback belong to the listening panel rather than the full reading surface. */
internal fun ListeningState.bodyPlayback(book: String, chapterKey: String?, follow: Boolean): ReaderPlayback {
    val owned = chapter?.takeIf { it.bookKey == book } ?: return ReaderPlayback()
    val sameChapter = owned.chapterKey == chapterKey
    val highlight = follow && sameChapter
    return ReaderPlayback(
        chapter = owned,
        paragraph = if (highlight) paragraph else -1,
        activeParagraph = if (sameChapter) paragraph else -1,
        chunkStart = if (sameChapter) chunkStart else 0,
        chunkEnd = if (sameChapter) chunkEnd else 0,
        highlightStart = if (sameChapter) highlightStart else 0,
        highlightEnd = if (sameChapter) highlightEnd else 0,
        playing = playing,
        preparing = preparing,
        completion = completion,
    )
}

@Composable
internal fun rememberBodyPlayback(
    source: StateFlow<ListeningState>, bookKey: String, chapterKey: String?, follow: Boolean,
): State<ReaderPlayback> {
    val latest = source.collectAsStateWithLifecycle()
    return remember(latest, bookKey, chapterKey, follow) {
        derivedStateOf(structuralEqualityPolicy()) { latest.value.bodyPlayback(bookKey, chapterKey, follow) }
    }
}
