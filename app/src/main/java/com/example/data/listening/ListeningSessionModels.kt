package com.example.data.listening

import com.example.data.ListeningChapter

internal data class StoppedSnapshot(
    val chapter: ListeningChapter,
    val paragraph: Int,
    val chunkStart: Int,
    val continuation: (suspend (ListeningChapter) -> ListeningChapter?)?,
    val sleep: SleepTimerState,
    val savedAt: Long,
) {
    fun validAt(now: Long): Boolean = now - savedAt in 0..10_000
}

internal class StopUndo(private val clock: () -> Long) {
    private var snapshot: StoppedSnapshot? = null

    fun record(value: StoppedSnapshot) { snapshot = value }
    fun clear() { snapshot = null }
    fun chapter(): ListeningChapter? = snapshot?.takeIf { it.validAt(clock()) }?.chapter
    fun consume(): StoppedSnapshot? = snapshot?.takeIf { it.validAt(clock()) }.also { clear() }
}

internal data class ListeningMedia(val title: String, val artist: String?, val album: String?, val cover: String?)

internal fun listeningMedia(chapter: ListeningChapter?, redact: Boolean): ListeningMedia =
    if (chapter == null || redact) ListeningMedia("听书", null, null, null)
    else ListeningMedia(chapter.title, chapter.bookTitle, chapter.author ?: chapter.onlineBook?.author, chapter.cover ?: chapter.onlineBook?.cover)
