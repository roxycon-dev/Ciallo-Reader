package com.example.source.impl

import com.example.comments.commentValue
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PixivComicCommentTest {
    @Test fun artworkSummaryAndRootsUseOffsetPaginationAndFilterDeletedComments() = runBlocking {
        MockWebServer().use { server ->
            val source = source(server)
            val roots = """{"comments":[{"id":91,"userName":"Reader","img":"https://example.org/avatar",
                "comment":" Comment ","commentDate":"2026-12-29","hasReplies":true},
                {"id":92,"comment":"Deleted","isDeleted":true},{"id":93,"comment":" "}],
                "hasNext":true,"totalCount":25}"""
            repeat(2) { server.enqueue(response(roots)) }
            server.enqueue(response("""{"comments":[{"id":94,"userName":"Other","comment":"Next"}],"hasNext":false}"""))

            assertTrue(source.supportsNovelComments)
            val summary = source.getChapterCommentSummary("101", "chapter").commentValue()
            assertEquals("chapter", summary.remoteChapterId)
            assertEquals(25, summary.bookReviewCount)
            assertEquals(0, summary.chapterCommentCount)
            val first = source.getBookReviews("101").commentValue()
            val item = first.items.single()
            assertEquals(listOf("91", "Reader", "https://example.org/avatar", "Comment", "2026-12-29"),
                listOf(item.id, item.author, item.avatarUrl, item.content, item.createdAtText))
            assertTrue(item.hasReplies && item.canLoadMoreReplies)
            assertEquals("pixiv", item.providerId)
            assertEquals("3", first.nextCursor)
            val next = source.getBookReviews("101", first.nextCursor).commentValue()
            assertEquals("Next", next.items.single().content)
            assertFalse(next.hasMore)
            assertNull(next.nextCursor)
            assertEquals(listOf(0, 0, 3).map { "/ajax/illusts/comments/roots?illust_id=101&offset=$it&limit=20&lang=zh" },
                List(3) {
                    val request = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
                    assertEquals("application/json", request.getHeader("Accept"))
                    assertEquals("https://www.pixiv.net/artworks/101", request.getHeader("Referer"))
                    request.path
                })
        }
    }

    @Test fun repliesUseTheCommentIdAndPageCursor() = runBlocking {
        MockWebServer().use { server ->
            val source = source(server)
            server.enqueue(response("""{"comments":[{"id":119,"userName":"Guest","replyToUserName":"Reader",
                "comment":"Reply","commentDate":"today"},{"id":120,"comment":"Deleted","deleted":1}],"hasNext":true}"""))
            server.enqueue(response("""{"comments":[],"hasNext":false}"""))
            val first = source.getCommentReplies("101", "chapter", "91").commentValue()
            val reply = first.items.single()
            assertEquals(listOf("119", "Guest", "Reader", "Reply", "today"),
                listOf(reply.id, reply.author, reply.replyToAuthor, reply.content, reply.createdAtText))
            assertEquals("2", first.nextCursor)
            val next = source.getCommentReplies("101", "chapter", "91", cursor = first.nextCursor).commentValue()
            assertTrue(next.items.isEmpty())
            assertNull(next.nextCursor)
            assertEquals(listOf(1, 2).map { "/ajax/illusts/comments/replies?comment_id=91&page=$it&lang=zh" },
                List(2) { server.takeRequest(3, TimeUnit.SECONDS)?.path })
        }
    }

    @Test fun artistPagesAndBadCursorsNeverRequestArtworkComments() = runBlocking {
        MockWebServer().use { server ->
            val source = source(server)
            assertEquals(0, source.getChapterCommentSummary("pixiv-user:101", "g").commentValue().bookReviewCount)
            assertTrue(source.getBookReviews("pixiv-user:101").commentValue().items.isEmpty())
            assertTrue(source.getCommentReplies("pixiv-user:101", "g", "91").commentValue().items.isEmpty())
            assertTrue(source.getBookReviews("101", "-1") is SourceResult.Error)
            assertTrue(source.getCommentReplies("101", "chapter", "not-a-comment-id") is SourceResult.Error)
            assertEquals(0, server.requestCount)
        }
    }

    private fun source(server: MockWebServer) =
        PixivSource(commentHost = server.url("/"), commentClient = { OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build() })

    private fun response(body: String) = MockResponse().setHeader("Content-Type", "application/json")
        .setBody("""{"error":false,"body":$body}""")
}
