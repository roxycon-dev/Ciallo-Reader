package com.example.source.impl

import com.example.comments.commentValue
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AutoNovelCommentTest {
    @Test fun readsForumRootsRepliesAndSummary() = runBlocking {
        MockWebServer().use { server ->
            val source = source(server)
            val root = """{"id":327740,"content":"Discussion","authorUsername":"Reader","replyCount":2,
                "createdAt":"2026-12-29","replies":[]}"""
            server.enqueue(MockResponse().setBody("""{"total":21,"items":[$root]}"""))
            server.enqueue(MockResponse().setBody("""{"total":21,"items":[$root]}"""))
            server.enqueue(MockResponse().setBody("""{"total":21,"items":[$root]}"""))
            server.enqueue(MockResponse().setBody("""{"total":21,"items":[{"id":327741,"content":"Reply",
                "authorUsername":"Guest","createdAt":"2026-12-30"}]}"""))
            assertTrue(source.supportsNovelComments)
            assertEquals(21, source.getChapterCommentSummary(BOOK, "chapter").commentValue().bookReviewCount)
            val page = source.getBookReviews(BOOK).commentValue()
            val item = page.items.single()
            assertEquals(listOf("327740", "Reader", "Discussion", "2026-12-29"),
                listOf(item.id, item.author, item.content, item.createdAtText))
            assertEquals(2, item.replyCount)
            assertTrue(item.hasReplies && item.canLoadMoreReplies)
            assertEquals("2", page.nextCursor)
            assertFalse(source.getBookReviews(BOOK, page.nextCursor).commentValue().hasMore)
            val replies = source.getCommentReplies(BOOK, "chapter", item.id).commentValue()
            assertEquals("Guest", replies.items.single().author)
            assertEquals("2", replies.nextCursor)
            for ((path, requestedPage) in listOf("" to 1, "" to 1, "" to 2, "/327740/reply" to 1)) {
                val request = server.takeRequest()
                assertEquals("/api/v1/external/comment/novel/web-syosetu-n2267be$path?page=$requestedPage&page_size=20", request.path)
                assertEquals("application/json", request.getHeader("Accept"))
                assertNull(request.getHeader("Authorization"))
            }
        }
    }

    @Test fun validatesForumIdentitiesBeforeMakingRequests() = runBlocking {
        MockWebServer().use { server ->
            val source = source(server)
            for (book in listOf("syosetu/../n2267be", "outside/n2267be", "n2267be")) {
                assertTrue((source.getBookReviews(book) as SourceResult.Error).exception is SourceException.ParseError)
            }
            assertTrue(source.getCommentReplies(BOOK, "chapter", "../reply") is SourceResult.Error)
            assertTrue(source.getBookReviews(BOOK, "0") is SourceResult.Error)
            assertEquals(0, server.requestCount)
        }
    }

    private fun source(server: MockWebServer) =
        AutoNovelSource(RuntimeEnvironment.getApplication(), server.url("/"), OkHttpClient(), forumBaseUrl = server.url("/"))

    private companion object { const val BOOK = "syosetu/n2267be" }
}
