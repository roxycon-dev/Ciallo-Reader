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

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class DoubanCommentProviderTest {
    @Test fun expiredLoginKeepsGuestShortReviewsAndFlagsTheSession() = runBlocking {
        MockWebServer().use { server ->
            val provider = DoubanCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0,
                readCookies = { "dbcl2=expired" }) { 100L }
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setBody("""{"total":5,"interests":[{"id":1,"comment":"公开短评"}]}"""))
            val summary = provider.getChapterCommentSummary("42", "42").commentValue()
            assertTrue(summary.sessionStale)
            assertEquals(5, summary.bookReviewCount)
            assertEquals("dbcl2=expired", server.takeRequest().getHeader("Cookie"))
            assertNull(server.takeRequest().getHeader("Cookie"))
        }
    }

    @Test fun ranksExactEditionsByRatingCountAndExtractsTheAuthor() = runBlocking {
        MockWebServer().use { server ->
            val provider = DoubanCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 100L }
            server.enqueue(MockResponse().setBody("""{"subjects":{"items":[
                {"target":{"id":"1","title":"三体","card_subtitle":"2020 / 出版社"}},
                {"target":{"id":"2","title":"另一部小说","rating":{"count":999}}},
                {"target":{"id":"3","title":"三体全集（全三册）","card_subtitle":"（日）测试作者 / 2023",
                    "abstract":"内容简介","pic":{"normal":"https://example.com/cover"},"rating":{"count":50}}},
                {"target":{"id":4,"title":"三体","card_subtitle":"〔日〕另一作者 / 译者","rating":{"count":50}}},
                {"target":{"id":"bad","title":"三体"}}
            ]}}"""))
            val books = provider.searchBooks(" 三体 ").commentValue()
            assertEquals(listOf("3", "4", "1", "2"), books.map { it.bookId })
            assertEquals(listOf("测试作者", "另一作者", "", ""), books.map { it.author })
            assertEquals("https://example.com/cover", books.first().coverUrl)
            assertEquals("内容简介", books.first().intro)
            val request = server.takeRequest()
            assertEquals("/rexxar/api/v2/search/subjects", request.requestUrl?.encodedPath)
            assertEquals("三体", request.requestUrl?.queryParameter("q"))
            assertEquals("book", request.requestUrl?.queryParameter("type"))
            assertEquals("10", request.requestUrl?.queryParameter("count"))
            assertEquals("https://m.douban.com/search/", request.getHeader("Referer"))
            assertNull(request.getHeader("Authorization"))
        }
    }

    @Test fun fallsBackToArraySuggestionsOnEmptyAndOnPrimaryRejection() = runBlocking {
        MockWebServer().use { server ->
            val provider = DoubanCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 100L }
            val suggestions = """[
                {"id":"81","type":"b","title":"示例","author_name":"李四","year":"2024","pic":"https://example.com/book"},
                {"id":"82","title":"示例再版"},{"id":"83","type":"m","title":"同名电影"},{"id":"0","title":"无效"}
            ]"""
            for (primary in listOf(MockResponse().setBody("""{"subjects":{"items":[]}}"""),
                MockResponse().setResponseCode(403))) {
                server.enqueue(primary)
                server.enqueue(MockResponse().setBody(suggestions))
                val books = provider.searchBooks("示例").commentValue()
                assertEquals(listOf("81", "82"), books.map { it.bookId })
                assertEquals("李四", books.first().author)
                assertEquals("2024", books.first().intro)
                server.takeRequest()
                val fallback = server.takeRequest()
                assertEquals("/j/subject_suggest", fallback.requestUrl?.encodedPath)
                assertEquals("示例", fallback.requestUrl?.queryParameter("q"))
                assertEquals("https://book.douban.com/", fallback.getHeader("Referer"))
            }
        }
    }

    @Test fun paginatesHotInterestsByOffsetAndScalesRatings() = runBlocking {
        MockWebServer().use { server ->
            val provider = DoubanCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0,
                readCookies = { "dbcl2=test-session" }) { 100L }
            val rows = JSONArray((1..20).map { index ->
                JSONObject("""{"id":$index,"comment":"短评","user":{"name":"豆友","avatar":"https://example.com/a"},
                    "create_time":"2025-05-12 17:02:01","vote_count":0,"rating":{"value":4,"max":5}}""")
                    .apply { if (index == 2) put("comment", " ") }
            })
            val firstPage = JSONObject().put("total", 21).put("interests", rows).toString()
            server.enqueue(MockResponse().setBody(firstPage))
            server.enqueue(MockResponse().setBody(firstPage))
            server.enqueue(MockResponse().setBody("""{"total":21,"interests":[
                {"id":21,"comment":"最后一条","vote_count":25,"rating":{"value":1,"max":0}}
            ]}"""))
            val chapter = provider.getChapters("3").commentValue().single()
            assertEquals("豆瓣热门短评", chapter.title)
            assertEquals(21, provider.getChapterCommentSummary("3", chapter.chapterId).commentValue().bookReviewCount)
            val first = provider.getBookReviews("3").commentValue()
            assertEquals(19, first.items.size)
            assertEquals("20", first.nextCursor)
            val review = first.items.first()
            assertEquals("豆友", review.author)
            assertEquals("https://example.com/a", review.avatarUrl)
            assertEquals("2025-05-12", review.createdAtText)
            assertEquals(8, review.ratingOutOfTen)
            assertTrue(review.isHot)
            val second = provider.getBookReviews("3", first.nextCursor).commentValue()
            assertNull(second.nextCursor)
            assertNull(second.items.single().ratingOutOfTen)
            assertTrue(second.items.single().isHot)
            for (start in listOf(0, 0, 20)) {
                val request = server.takeRequest()
                assertEquals("/rexxar/api/v2/book/3/interests?count=20&order_by=hot&start=$start", request.path)
                assertEquals("https://m.douban.com/book/subject/3/", request.getHeader("Referer"))
                assertEquals("dbcl2=test-session", request.getHeader("Cookie"))
            }
            assertTrue(provider.getBookReviews("../3") is SourceResult.Error)
            assertTrue(provider.getBookReviews("3", "0") is SourceResult.Error)
            assertEquals(3, server.requestCount)
        }
    }
}
