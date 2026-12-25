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
    val chunkStart: Int = 0,
    val chunkEnd: Int = 0,
    val playing: Boolean = false,
    val preparing: Boolean = false,
    val completion: Long = 0,
)

/** Paragraph/sentence changes invalidate a visible highlight only; timers and voice/error
 * feedback belong to the listening panel rather than the full reading surface. */
internal fun ListeningState.bodyPlayback(book: String, chapterKey: String?, follow: Boolean): ReaderPlayback {
    val owned = chapter?.takeIf { it.bookKey == book } ?: return ReaderPlayback()
    val highlight = follow && (playing || preparing) && owned.chapterKey == chapterKey
    return ReaderPlayback(
        chapter = owned,
        paragraph = if (highlight) paragraph else -1,
        chunkStart = if (highlight) chunkStart else 0,
        chunkEnd = if (highlight) chunkEnd else 0,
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
