package com.example.ui.reader

import com.example.comments.AnchorKind
import com.example.comments.PillKind
import com.example.comments.ResolvedParagraphComments

internal fun filterHighlightThreshold(
    paragraph: ResolvedParagraphComments, minCount: Int,
): ResolvedParagraphComments? {
    if (minCount <= 0) return paragraph
    val visibleSpans = paragraph.spans.filter { it.pillKind != PillKind.HIGHLIGHT || it.count >= minCount }
    return if (paragraph.pillKind == PillKind.HIGHLIGHT) {
        val effective = paragraph.highlightCount.takeIf { it > 0 } ?: paragraph.totalCount
        if (effective < minCount && visibleSpans.isEmpty()) null
        else paragraph.copy(
            spans = visibleSpans,
            highlightRanges = visibleSpans.map { it.range }.distinct(),
            kind = if (visibleSpans.isEmpty() && paragraph.kind == AnchorKind.QUOTE) AnchorKind.PARAGRAPH_TEXT else paragraph.kind,
        )
    } else {
        paragraph.copy(
            spans = visibleSpans,
            highlightRanges = visibleSpans.map { it.range }.distinct(),
            highlightCount = if (paragraph.highlightCount >= minCount) paragraph.highlightCount else 0,
            kind = if (visibleSpans.isEmpty() && paragraph.kind == AnchorKind.QUOTE) AnchorKind.PARAGRAPH_TEXT else paragraph.kind,
        )
    }
}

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
    val highlightMinCount: Int = 0,
) {
    fun decor(offset: Int, length: Int): CommentDecor? {
        val data = comments ?: return null
        if (data.bundle.paragraphs.isEmpty()) return null
        val entries = data.index.inRange(offset, offset + length)
            .filter { it.index in data.bundle.paragraphs }.toList()
        if (entries.isEmpty()) return null
        val paragraphs = buildMap {
            for (entry in entries) {
                val filtered = filterHighlightThreshold(data.bundle.paragraphs.getValue(entry.index), highlightMinCount)
                if (filtered != null) put(entry.index, filtered)
            }
        }
        if (paragraphs.isEmpty()) return null
        val visible = entries.filter { it.index in paragraphs }
        return CommentDecor(data.bundle.summary?.remoteChapterId.orEmpty() + "/" + chapter, chapter,
            paragraphs, visible.associate { it.index to it.offset - offset }, paragraphs.hashCode(),
            showUnderlines, showPills, showHeatRail, visible.associate { it.index to it.text })
    }
}

internal data class CommentLocation(val chapter: Int, val paragraph: Int, val request: Long)
