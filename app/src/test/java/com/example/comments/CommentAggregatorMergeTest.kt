package com.example.comments

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class CommentAggregatorMergeTest {
    private val text = "A long paragraph with plenty of quoted words to match exactly."
    private fun partial(id: String, entries: List<ParagraphCommentSummary>, paragraphs: List<String> = listOf(text)): ChapterCommentUiBundle {
        val summary = ChapterCommentSummary(id, id, id + "-book", id + "-chapter", paragraphSummaries = entries)
        val anchored = CommentMatcher.anchorParagraphsDetailed(paragraphs, summary, true)
        return ChapterCommentUiBundle(summary, anchored.anchored, testBinding(id), unanchoredSummaries = anchored.unanchored)
    }

    @Test fun commentsWinWithoutAddingHighlightsAndMergeIsOrderIndependent() {
        val good = ParagraphCommentSummary(0, text, 120, "1")
        val a = partial("qidian", listOf(good))
        val b = partial("zongheng", listOf(good.copy(count = 15, anchorId = "2")))
        val c = partial("weread", listOf(good.copy(count = 8_000, pillKind = PillKind.HIGHLIGHT, anchorId = "3")))
        val ids = listOf("qidian", "zongheng", "weread")
        val set = CommentBindingSet(localBookKey = "book", sources = ids.map(::testBinding))
        val providers = listOf(a, b, c)
        val orders = providers.flatMap { first -> (providers - first).map { second ->
            listOf(first, second, (providers - first - second).single())
        } }
        val merges = orders.map { order ->
            CommentAggregator.merge(order.associateBy { checkNotNull(it.summary).providerId },
                order.associate { checkNotNull(it.summary).providerId to ProviderStatus.OK }, set, 1)
        }
        assertEquals(1, merges.distinct().size)
        val resolved = merges.first().paragraphs.getValue(0)
        assertEquals(135, resolved.totalCount)
        assertEquals(135, resolved.commentCount)
        assertEquals(8000, resolved.highlightCount)
        assertEquals(PillKind.COMMENT, resolved.pillKind)
        assertEquals(ids.toSet(), resolved.spans.single().providerIds)
        assertEquals(ids, resolved.refs.map { it.providerId })
        assertEquals("zongheng-chapter", resolved.refs[1].remoteChapterId)
    }

    @Test fun spanOverlapClipsLowerRankAndMergesCloseContainment() {
        val a = QuoteSpan(5..15, CommentHeat.WARM, "a", 10, "a", providerIds = setOf("qidian"))
        val b = QuoteSpan(6..14, CommentHeat.BLAZING, "b", 900, "b", providerIds = setOf("weread"), pillKind = PillKind.HIGHLIGHT)
        val c = QuoteSpan(12..22, CommentHeat.HOT, "c", 5, "c", providerIds = setOf("zongheng"))
        val d = QuoteSpan(0..7, CommentHeat.WARM, "d", 1, "d")
        val merged = CommentAggregator.mergeSpans(listOf(c, d, b, a))
        assertEquals(listOf(0..4, 5..15, 16..22), merged.map { it.range })
        assertEquals(CommentHeat.BLAZING, merged[1].heat)
        assertEquals(setOf("qidian", "weread"), merged[1].providerIds)
    }

    @Test fun ordinalProducesNoUnderlineAndProviderHeatUsesItsOwnChapterPercentiles() {
        val body = (0..19).map { "正文内容段落编号第 \${it} 段" }
        val qidian = partial("qidian", body.indices.map { ParagraphCommentSummary(it, count = 2_000 - it) }, body)
        val zongheng = partial("zongheng", body.indices.map {
            ParagraphCommentSummary(it, body[it], if (it == 19) 7 else 1)
        }, body)
        val set = CommentBindingSet(localBookKey = "book", sources = listOf(testBinding("qidian"), testBinding("zongheng")))
        val merged = CommentAggregator.merge(mapOf("qidian" to qidian, "zongheng" to zongheng), emptyMap(), set, 1)
        assertEquals(CommentHeat.BLAZING, merged.paragraphs.getValue(19).heat)
        assertEquals(setOf("zongheng"), merged.paragraphs.getValue(19).spans.single().providerIds)
        assertTrue(qidian.paragraphs.values.all { it.spans.isEmpty() && it.summaries.single().anchorConfidence == AnchorConfidence.ORDINAL })
    }

    @Test fun oneProviderPreservesLegacyDisplayResults() {
        val a = partial("qidian", listOf(
            ParagraphCommentSummary(0, text, 18, "a"),
            ParagraphCommentSummary(null, "No match in this chapter", 2, "b", exactQuoteOnly = true),
        ))
        val set = CommentBindingSet(localBookKey = "book", sources = listOf(testBinding("qidian")))
        val merged = CommentAggregator.merge(mapOf("qidian" to a), emptyMap(), set, 1)
        val old = a.paragraphs.getValue(0)
        val new = merged.paragraphs.getValue(0)
        assertEquals(old.spans, new.spans)
        assertEquals(old.pillKind, new.pillKind)
        assertEquals(old.totalCount, new.totalCount)
        assertEquals(a.unanchoredSummaries, merged.unanchoredSummaries)
    }

    @Test fun mergeSpansCombinesAvatarsAndCountsByKind() {
        val c1 = QuoteSpan(5..15, CommentHeat.WARM, "c1", 12, "text", listOf("u1", "u2"), setOf("qidian"), PillKind.COMMENT)
        val c2 = QuoteSpan(5..15, CommentHeat.HOT, "c2", 8, "text", listOf("u2", "u3", "u4"), setOf("zongheng"), PillKind.COMMENT)
        val mergedComment = CommentAggregator.mergeSpans(listOf(c1, c2)).single()
        assertEquals(20, mergedComment.count)
        assertEquals(listOf("u1", "u2", "u3"), mergedComment.avatars)
        assertEquals(setOf("qidian", "zongheng"), mergedComment.providerIds)

        val h1 = QuoteSpan(5..15, CommentHeat.HOT, "h1", 500, "text", listOf("a1"), setOf("weread"), PillKind.HIGHLIGHT)
        val h2 = QuoteSpan(6..14, CommentHeat.BLAZING, "h2", 800, "text", listOf("a2"), setOf("weread"), PillKind.HIGHLIGHT)
        val mergedHighlight = CommentAggregator.mergeSpans(listOf(h1, h2)).single()
        assertEquals(800, mergedHighlight.count)
        assertEquals(listOf("a2", "a1"), mergedHighlight.avatars)
    }

    @Test fun pageTreatsUnsupportedCommentExceptionAsDoneWithoutError() = kotlinx.coroutines.runBlocking {
        val page = CommentAggregator.page(setOf("qidian", "ihuaben"), null, CommentSort.HOT, 0L) { id, _ ->
            if (id == "ihuaben") unsupportedComments()
            else com.example.source.SourceResult.Success(NovelCommentPage(listOf(comment(id, 1, 10))))
        }
        assertEquals(listOf("qidian"), page.items.map { it.providerId })
        assertTrue(page.providerStatus.isEmpty())
    }
}
