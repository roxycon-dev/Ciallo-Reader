package com.example.comments

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

internal suspend fun ChapterCommentSummary.enrichParagraphs(
    limit: Int, load: suspend (ParagraphCommentSummary) -> ParagraphCommentSummary,
): ChapterCommentSummary {
    val permits = Semaphore(3)
    val selected = paragraphSummaries.indices
        .sortedByDescending { paragraphSummaries[it].count }
        .take(limit)
    val results = ConcurrentHashMap<Int, ParagraphCommentSummary>()
    withTimeoutOrNull(8_000) {
        coroutineScope {
            for (index in selected) launch {
                permits.withPermit {
                    val entry = paragraphSummaries[index]
                    withTimeoutOrNull(6_000) { load(entry) }?.let { results[index] = it }
                }
            }
        }
    }
    return copy(paragraphSummaries = paragraphSummaries.mapIndexed { index, entry -> results[index] ?: entry })
}

internal fun ParagraphCommentSummary.withCommentQuotes(items: List<NovelCommentItem>): ParagraphCommentSummary {
    val grouped = items.mapNotNull { item ->
        item.quoteText?.trim()?.takeIf(String::isNotBlank)?.let { text ->
            Triple(CommentMatcher.normalizeAnchorText(text), text, item.avatarUrl)
        }
    }.filter { it.first.isNotEmpty() }.groupBy { it.first }
    val longest = grouped.values.flatten().maxByOrNull { it.second.length }?.second
    val paragraph = anchorText ?: longest ?: return this
    val normalizedParagraph = CommentMatcher.normalizeAnchorText(paragraph)
    val quotes = grouped.values.mapNotNull { group ->
        val (normalized, text) = group.first()
        if (text.length < 4 || text.length >= paragraph.length * 0.85 || normalized == normalizedParagraph) {
            return@mapNotNull null
        }
        QuoteHeat(text, group.size, group.mapNotNull { it.third }.distinct().take(5))
    }
    return copy(anchorText = paragraph, quotes = quotes)
}
