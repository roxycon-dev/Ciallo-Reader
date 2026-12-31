package com.example.comments

import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class BangumiCommentProviderTest {
    @Test fun searchesBookSubjectsAndPagesPublicShortReviews() = runBlocking {
        MockWebServer().use { server ->
            val provider = BangumiCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 100L }
            server.enqueue(MockResponse().setBody("""{"list":[{"id":123,"name":"原題","name_cn":"轻小说",
                "images":{"common":"https://example.com/cover"},"summary":"简介"}]}"""))
            val book = provider.searchBooks("轻小说").commentValue().single()
        assertEquals(CommentRemoteBook("bangumi", "Bangumi", "123", "轻小说",
                coverUrl = "https://example.com/cover", intro = "简介"), book)
            val search = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals(listOf("search", "subject", "轻小说"), search.requestUrl?.pathSegments)
            assertEquals("1", search.requestUrl?.queryParameter("type"))
            assertEquals("medium", search.requestUrl?.queryParameter("responseGroup"))
            assertNull(search.getHeader("Authorization"))

            val rows = JSONArray((1..20).map { index -> JSONObject().put("id", index).put("comment", "短评 $index")
                .put("rate", if (index == 1) 9 else 0)
                .put("user", JSONObject().put("nickname", "读者").put("avatar",
                    JSONObject().put("medium", "https://example.com/avatar"))) })
            val firstPage = JSONObject().put("data", rows).put("total", 21).toString()
            server.enqueue(MockResponse().setBody(firstPage))
            server.enqueue(MockResponse().setBody(firstPage))
            server.enqueue(MockResponse().setBody("""{"total":21,"data":[{"id":21,"comment":"末条","rate":11}]}"""))
            val chapter = provider.getChapters(book.bookId).commentValue().single()
            assertEquals(21, provider.getChapterCommentSummary(book.bookId, chapter.chapterId).commentValue().bookReviewCount)
            val first = provider.getBookReviews(book.bookId).commentValue()
            assertEquals("20", first.nextCursor)
            assertEquals(20, first.items.size)
            assertEquals("短评 1", first.items.first().content)
            assertEquals(9, first.items.first().ratingOutOfTen)
            assertTrue(first.items.first().isHot)
            assertEquals("https://example.com/avatar", first.items.first().avatarUrl)
            assertNull(first.items[1].ratingOutOfTen)
            val second = provider.getBookReviews(book.bookId, first.nextCursor).commentValue()
            assertFalse(second.hasMore)
            assertNull(second.nextCursor)
            assertEquals("末条", second.items.single().content)
            assertNull(second.items.single().ratingOutOfTen)
            for (offset in listOf(0, 0, 20)) {
                val request = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
                assertEquals("/p1/subjects/123/comments?limit=20&offset=$offset", request.path)
                assertNull(request.getHeader("Authorization"))
            }
            assertTrue(provider.getBookReviews(book.bookId, "-1") is SourceResult.Error)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun ordersExactNormalizedTitlesByTotalCollectionAndPreservesTiedSearchRank() = runBlocking {
        MockWebServer().use { server ->
            val provider = BangumiCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 100L }
            server.enqueue(MockResponse().setBody("""{"list":[
                {"id":334492,"name_cn":"诡秘之主","collection":{"collect":19}},
                {"id":12,"name_cn":"另一部作品","collection":{"collect":100000}},
                {"id":290411,"name_cn":"詭秘之主（同名动画原著）",
                    "collection":{"wish":4,"collect":5,"doing":6,"on_hold":3,"dropped":2}},
                {"id":13,"name_cn":"诡秘之主","collection":{"collect":20}},
                {"id":14,"name_cn":"诡秘之主"}
            ]}"""))
            val books = provider.searchBooks("诡秘之主").commentValue()
            assertEquals(listOf("290411", "13", "334492", "12", "14"), books.map { it.bookId })
        }
    }

    @Test fun retriesTraditionalChineseQueryWithSimplifiedFallback() = runBlocking {
        MockWebServer().use { server ->
            val provider = BangumiCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 100L }
            server.enqueue(MockResponse().setBody("""{"list":[]}"""))
            server.enqueue(MockResponse().setBody("""{"list":[{"id":456,"name":"お兄ちゃんはおしまい！","name_cn":"别当欧尼酱了！"}]}"""))
            val books = provider.searchBooks("別當歐尼醬了！").commentValue()
            assertEquals(listOf("456"), books.map { it.bookId })
            val firstReq = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            val secondReq = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("別當歐尼醬了！", firstReq.requestUrl?.pathSegments?.last())
            assertEquals("别当欧尼酱了！", secondReq.requestUrl?.pathSegments?.last())
        }
    }
}
