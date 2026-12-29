package com.example.comments

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ZonghengCommentProviderTest {
    @Test fun parsesSearchAndOrdersDistinctChapterLinks() = runBlocking {
        MockWebServer().use { server ->
            val provider = provider(server)
            server.enqueue(MockResponse().setBody("""{"data":{"datas":{"list":[{"bookId":42,"name":"<font>星河</font>传",
                "authorName":"作者","coverUrl":"cover/a.jpg","description":"<i>简介</i>"}]}}}"""))
            server.enqueue(MockResponse().setBody("""<a href="/chapter/42/52.html">开头</a>
                <a href="https://read.zongheng.com/chapter/42/55.html">后续</a>
                <a href="/chapter/42/52.html">重复</a><a href="/chapter/99/53.html">其他作品</a>"""))
            val book = provider.searchBooks(" 星河传 ").commentValue().single()
            assertEquals("星河传", book.title)
            assertEquals("作者", book.author)
            assertEquals("https://static.zongheng.com/upload/cover/a.jpg", book.coverUrl)
            assertEquals("简介", book.intro)
            assertEquals(listOf(CommentRemoteChapter("52", "开头", 0), CommentRemoteChapter("55", "后续", 1)),
                provider.getChapters("42").commentValue())
            val url = server.takeRequest().requestUrl!!
            assertEquals("/search/book", url.encodedPath)
            assertEquals("星河传", url.queryParameter("keyword"))
            assertEquals("1", url.queryParameter("pageNo"))
            assertEquals("10", url.queryParameter("pageNum"))
            assertEquals("/showchapter/42.html", server.takeRequest().path)
        }
    }

    @Test fun joinsParagraphsByMarkupOrThreadQuoteAndPaginatesBothFeeds() = runBlocking {
        MockWebServer().use { server ->
            val provider = provider(server)
            val openingCode = "5396804d5d126f9dc8277b3be586fc72"
            server.enqueue(MockResponse().setBody(""" cb({"data":[{"refParagraphCode":"$openingCode","count":3},
                {"refParagraphCode":"opaque-b","count":2},{"refParagraphCode":"empty","count":0}]}); """))
            server.enqueue(MockResponse().setBody("""<article data-forumid="17"><p>An opening paragraph</p></article>"""))
            server.enqueue(MockResponse().setBody(feed(89, 88, "Chapter comment", total = 31)))
            server.enqueue(MockResponse().setBody(feed(91, 90, "Paragraph comment", "The second paragraph")))
            server.enqueue(MockResponse().setBody(feed(89, 88, "Chapter comment")))
            server.enqueue(MockResponse().setBody(feed(88, 0, "Earlier comment")))
            server.enqueue(MockResponse().setBody(feed(91, 90, "Paragraph comment", "The second paragraph")))
            server.enqueue(MockResponse().setBody(feed(90, 0, "Earlier reply", "The second paragraph")))

            val summary = provider.getChapterCommentSummary("42", "52").commentValue()
            assertEquals(31, summary.chapterCommentCount)
            assertEquals(listOf(openingCode, "opaque-b"), summary.paragraphSummaries.map { it.anchorId })
            assertTrue(summary.paragraphSummaries.all { it.paragraphIndex == null })
            val anchors = CommentMatcher.anchorParagraphs(listOf("An opening paragraph", "The second paragraph"), summary, false)
            assertEquals(listOf(3, 2), anchors.values.map { it.totalCount })
            val chapterPage = provider.getChapterComments("42", "52").commentValue()
            assertEquals("88", chapterPage.nextCursor)
            assertEquals("Earlier comment", provider.getChapterComments("42", "52", chapterPage.nextCursor)
                .commentValue().items.single().content)
            val paragraphPage = provider.getParagraphComments("42", "52", 1, "opaque-b").commentValue()
            val item = paragraphPage.items.single()
            assertEquals(listOf("Reader", "The second paragraph", "opaque-b"), listOf(item.author, item.quoteText, item.paragraphAnchorId))
            assertEquals(4, item.likes)
            assertEquals("90", paragraphPage.nextCursor)
            assertNull(provider.getParagraphComments("42", "52", 1, "opaque-b", paragraphPage.nextCursor).commentValue().nextCursor)

            val codes = server.takeRequest()
            assertEquals("/api/forums/paragraphCodes", codes.requestUrl?.encodedPath)
            assertEquals("https://read.zongheng.com/chapter/42/52.html", codes.getHeader("Referer"))
            assertEquals("", codes.requestUrl?.queryParameter("fontVersion"))
            assertEquals("cb", codes.requestUrl?.queryParameter("callback"))
            assertEquals("/chapter/42/52.html", server.takeRequest().path)
            val requests = List(6) { server.takeRequest().requestUrl!! }
            assertTrue(requests.all { it.encodedPath == "/api/forums/comments" && it.queryParameter("forumId") == "17" })
            assertEquals(listOf("0", "2", "0", "0", "2", "2"), requests.map { it.queryParameter("commentsType") })
            assertEquals(listOf(null, "opaque-b", null, null, "opaque-b", "opaque-b"), requests.map { it.queryParameter("refParagraphCode") })
            assertEquals(listOf(null, null, null, "88", null, "90"), requests.map { it.queryParameter("lastThreadId") })
        }
    }

    private fun provider(server: MockWebServer) = server.url("/").let { host ->
        ZonghengCommentProvider(OkHttpClient(), host, host, host, host, 0)
    }

    private fun feed(thread: Int, next: Int, content: String, quote: String = "", total: Int = 1) =
        """cb({"data":{"lastThreadId":$next,"total":$total,"chapterPost":[{"threadId":$thread,"content":"$content",
             "nickName":"Reader","upvoteNum":4,"createTime":"2026-12-29","postNum":2,"refChapterContent":"$quote"}]}});"""
}
