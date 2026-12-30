package com.example.comments

import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AggregateCursorTest {
    @Test fun roundTripsProviderPositionsAndPreservesFailures() {
        val position = AggregateCursor(CommentSort.HOT, mapOf(
            "qidian" to AggregatePosition("2", 7),
            "weread" to AggregatePosition(done = true, error = ProviderStatus.LOGIN)), setOf("1234"))
        assertEquals(position, AggregateCursor.decode(position.encode()))
        assertTrue(position.encode().matches(Regex("[A-Za-z0-9_-]+")))
    }

    @Test fun offsetsResumeAndOptionalProviderMayJoinAfterExhaustion() = runTest {
        val rows = (1..9).map { comment("qidian", it, 10 - it) }
        val first = CommentAggregator.page(setOf("qidian"), null, CommentSort.HOT, 0L, size = 3) { _, _ ->
            SourceResult.Success(NovelCommentPage(rows))
        }
        val encoded = checkNotNull(first.nextCursor)
        assertEquals(3, AggregateCursor.decode(encoded).providers["qidian"]?.offset)
        val resumed = CommentAggregator.page(setOf("qidian"), encoded, CommentSort.HOT, 0L) { _, cursor ->
            assertNull(cursor)
            SourceResult.Success(NovelCommentPage(rows))
        }
        assertEquals(rows.drop(3), resumed.items)
        assertFalse(resumed.hasMore)
        val newItem = comment("zongheng", 2, 8)
        val joined = CommentAggregator.page(setOf("qidian", "zongheng"), resumed.aggregateCursor, CommentSort.HOT, 0L) { id, _ ->
            assertEquals("zongheng", id)
            SourceResult.Success(NovelCommentPage(listOf(newItem)))
        }
        assertEquals(listOf(newItem), joined.items)
    }

    @Test fun dedupesAcrossProviderPagesAndSurvivesMidPageFailure() = runTest {
        val shared = "This is the same substantial review posted on two websites."
        val seen = mutableListOf<NovelCommentItem>()
        var cursor: String? = null
        repeat(5) { page ->
            val result = CommentAggregator.page(setOf("qidian", "zongheng"), cursor, CommentSort.HOT, 0L) { id, native ->
                val index = native?.toInt() ?: 0
                if (id == "qidian" && index > 0) SourceResult.Error(SourceException.NetworkError("offline"))
                else {
                    val repeated = comment(id, 0, 9).copy(content = shared)
                    SourceResult.Success(NovelCommentPage(listOf(repeated, comment(id, index + 1, 5)),
                        index < 4, (index + 1).toString()))
                }
            }
            seen += result.items
            if (page == 1) assertEquals(ProviderStatus.FAILED, result.providerStatus["qidian"])
            cursor = result.nextCursor
            assertEquals(page < 4, result.hasMore)
        }
        assertEquals(1, seen.count { it.content == shared })
        assertEquals(seen.size, seen.map { it.providerId to it.id }.distinct().size)
        assertEquals(7, seen.size)
    }
}

internal fun comment(provider: String, index: Int, likes: Int, timestamp: String? = null) = NovelCommentItem(
    index.toString(), "Author", content = "Row " + index, providerId = provider, likes = likes, createdAtText = timestamp,
)
