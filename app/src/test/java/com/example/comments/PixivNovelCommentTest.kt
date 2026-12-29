package com.example.comments

import com.example.source.SourceResult
import com.example.source.impl.PixivNovelSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PixivNovelCommentTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun readsPublicWorkCommentsAndPagesPastDeletedRows() = runBlocking {
        MockWebServer().use { server ->
            val source = PixivNovelSource(api = { error("Authenticated API called") },
                commentHost = server.url("/"), commentClient = { OkHttpClient() })
            val firstPage = """{"error":false,"body":{"hasNext":true,"totalCount":24,"comments":[
                {"id":41,"userName":"读者","img":"https://i.pximg.net/avatar.jpg","comment":"很好看",
                    "commentDate":"2026-12-28","hasReplies":true},
                {"id":42,"comment":""}, {"id":43,"isDeleted":true,"comment":"deleted"}
            ]}}"""
            repeat(2) { server.enqueue(MockResponse().setBody(firstPage)) }
            server.enqueue(MockResponse().setBody("""{"error":false,"body":{"hasNext":false,"comments":[
                {"id":"44","userName":"次の読者","comment":"期待续篇"}
            ]}}"""))

            assertTrue(source.probeNovelComments())
            val summary = source.getChapterCommentSummary("123", "456").commentValue()
            assertEquals("pixiv_novel", summary.providerId)
            assertEquals("456", summary.remoteChapterId)
            assertEquals(24, summary.bookReviewCount)
            assertEquals(0, summary.chapterCommentCount)
            assertTrue(source.getChapterComments("123", "456").commentValue().items.isEmpty())

            val page = source.getBookReviews("123").commentValue()
            val item = page.items.single()
            assertEquals("41", item.id)
            assertEquals("读者", item.author)
            assertEquals("https://i.pximg.net/avatar.jpg", item.avatarUrl)
            assertEquals("很好看", item.content)
            assertEquals("2026-12-28", item.createdAtText)
            assertTrue(item.hasReplies)
            assertTrue(item.canLoadMoreReplies)
            assertEquals(page, CommentJson.page(CommentJson.page(page), source.id))
            assertEquals("3", page.nextCursor)
            val next = source.getBookReviews("123", page.nextCursor).commentValue()
            assertEquals("44", next.items.single().id)
            assertFalse(next.hasMore)
            for (offset in listOf(0, 0, 3)) {
                val request = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
                assertEquals("/ajax/novels/comments/roots?novel_id=123&offset=$offset&limit=20&lang=zh", request.path)
                assertEquals("GET", request.method)
                assertEquals("https://www.pixiv.net/novel/show.php?id=123", request.getHeader("Referer"))
                assertTrue(request.getHeader("User-Agent").orEmpty().contains("Windows NT"))
                assertNull(request.getHeader("Authorization"))
                assertNull(request.getHeader("Cookie"))
            }
        }
    }

    @Test fun loadsAndPaginatesRepliesByCommentId() = runBlocking {
        MockWebServer().use { server ->
            val source = PixivNovelSource(commentHost = server.url("/"), commentClient = { OkHttpClient() })
            server.enqueue(MockResponse().setBody("""{"error":false,"body":{"hasNext":true,"comments":[
                {"id":51,"userName":"回复者","comment":"同感","commentDate":"2026-12-29","replyToUserName":"读者"},
                {"id":52,"isDeleted":true,"comment":"deleted"}]}}"""))
            server.enqueue(MockResponse().setBody("""{"error":false,"body":{"hasNext":false,"comments":[
                {"id":53,"userName":"另一位读者","comment":"期待续篇"}]}}"""))
            val first = source.getCommentReplies("123", "123", "41").commentValue()
            assertEquals(NovelCommentReply("51", "回复者", "读者", "同感", createdAtText = "2026-12-29"), first.items.single())
            assertEquals("2", first.nextCursor)
            val second = source.getCommentReplies("123", "123", "41", cursor = first.nextCursor).commentValue()
            assertEquals("53", second.items.single().id)
            assertNull(second.nextCursor)
            for (page in 1..2) {
                val request = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
                assertEquals("/ajax/novels/comments/replies?comment_id=41&page=$page&lang=zh", request.path)
                assertEquals("https://www.pixiv.net/novel/show.php?id=123", request.getHeader("Referer"))
            }
        }
    }

    @Test fun importedPixivEditionReadsPublicReviewsWithoutAnAuthenticatedCatalogue() = runBlocking {
        MockWebServer().use { server ->
            val source = PixivNovelSource(api = { error("Authenticated catalogue called") },
                commentHost = server.url("/"), commentClient = { OkHttpClient() })
            server.enqueue(MockResponse().setBody("""{"error":false,"body":{"hasNext":false,"comments":[
                {"id":41,"userName":"读者","comment":"很好看"}
            ]}}"""))
            val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
                CommentCacheStore(directory.root.resolve("cache.json")), emptyList(), nativeSource = { source })
            val bundle = repository.loadChapterSummary("local", "测试书", "作者", 2, "第三章", emptyList(),
                nativeSourceId = source.id, nativeBookId = "123")
            assertTrue(bundle.isNativeSource)
            assertEquals("123", bundle.summary?.remoteChapterId)
            assertEquals(1, bundle.bookReviewCount)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun rejectsInvalidIdsCursorsAndErrorEnvelopes() = runBlocking {
        MockWebServer().use { server ->
            val source = PixivNovelSource(commentHost = server.url("/"), commentClient = { OkHttpClient() })
            assertTrue(source.getBookReviews("123&offset=9") is SourceResult.Error)
            assertTrue(source.getBookReviews("123", "-3") is SourceResult.Error)
            assertEquals(0, server.requestCount)
            server.enqueue(MockResponse().setBody("""{"error":true,"body":[]}"""))
            assertTrue(source.getBookReviews("123") is SourceResult.Error)
        }
    }
}
