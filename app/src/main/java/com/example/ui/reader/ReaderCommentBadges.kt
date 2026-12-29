package com.example.ui.reader

internal data class ReaderCommentOverlay(
    val chapter: Int,
    val comments: ReaderChapterComments?,
    val showUnderlines: Boolean,
    val showPills: Boolean,
    val showHeatRail: Boolean,
    val hits: ReaderCommentBadgeHits,
    val history: CommentRevealHistory,
    val open: (CommentHitTarget) -> Unit,
    val located: CommentLocation? = null,
) {
    fun decor(offset: Int, length: Int): CommentDecor? {
        val data = comments ?: return null
        if (data.bundle.paragraphs.isEmpty()) return null
        val entries = data.index.inRange(offset, offset + length)
            .filter { it.index in data.bundle.paragraphs }.toList()
        if (entries.isEmpty()) return null
        val paragraphs = entries.associate { it.index to data.bundle.paragraphs.getValue(it.index) }
        return CommentDecor(data.bundle.summary?.remoteChapterId.orEmpty() + "/" + chapter, chapter,
            paragraphs, entries.associate { it.index to it.offset - offset }, paragraphs.hashCode(),
            showUnderlines, showPills, showHeatRail, entries.associate { it.index to it.text })
    }
}

internal data class CommentLocation(val chapter: Int, val paragraph: Int, val request: Long)
