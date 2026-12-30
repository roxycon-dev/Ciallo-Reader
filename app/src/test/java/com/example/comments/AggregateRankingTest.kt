package com.example.comments

import org.junit.Assert.*
import org.junit.Test

class AggregateRankingTest {
    @Test fun normalizesLikesAndProtectsHeadsAndDiversity() {
        val a = (1..20).map { comment("qidian", it, (21 - it) * 100) }
        val b = (1..10).map { comment("weread", it, 21 - it) }
        val ranked = CommentAggregator.rank(mapOf("qidian" to a, "weread" to b), CommentSort.HOT, true, 0L, 20)
        assertEquals(20, ranked.size)
        assertEquals(setOf(a[0], a[1], b[0], b[1]), ranked.take(4).toSet())
        assertTrue(ranked.count { it.providerId == "qidian" } <= 12)
        assertTrue(ranked.windowed(4).none { group -> group.all { it.providerId == group.first().providerId } })
    }

    @Test fun latestOrderPlacesMissingDatesLastWithStableProviderTies() {
        val a = comment("qidian", 1, 1000, "2025-01-01")
        val b = comment("weread", 1, 1, "2026-01-01T12:00:00Z")
        val c = comment("qidian", 2, 3000)
        val d = comment("weread", 2, 1000)
        assertEquals(listOf(b, a, c, d), CommentAggregator.rank(
            mapOf("weread" to listOf(d, b), "qidian" to listOf(c, a)), CommentSort.LATEST, true, 0L, 20))
    }

    @Test fun hotScoreBoostsHotFlagAndUsesRatingWhenLikesAreZero() {
        val plain = comment("qidian", 1, 5)
        val hot = plain.copy(id = "hot", isHot = true)
        val unrated = NovelCommentItem("u", "A", content = "unrated", providerId = "douban")
        val tenStar = NovelCommentItem("r", "B", content = "great", providerId = "douban", ratingOutOfTen = 10)
        assertEquals("hot", CommentAggregator.rank(mapOf("qidian" to listOf(plain, hot)), CommentSort.HOT, false, 0L, 2).first().id)
        assertEquals("r", CommentAggregator.rank(mapOf("douban" to listOf(unrated, tenStar)), CommentSort.HOT, false, 0L, 2).first().id)
    }
}
