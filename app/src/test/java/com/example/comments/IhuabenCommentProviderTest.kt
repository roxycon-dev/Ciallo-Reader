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
class IhuabenCommentProviderTest {
    @Test fun usesParagraphTextAndKeepsOnlyAQuotedExcerptAsASpan() = runBlocking {
        MockWebServer().use { server ->
            val provider = IhuabenCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0)
            server.enqueue(MockResponse().setBody("""{"pageUtil":{"pageList":[
                {"id":91,"content":"读者的评论","paragraphContent":"他在雨中等了很久，终于看到屋里的灯光。",
                 "quoteContent":"终于看到屋里的灯光"}
            ]}}"""))
            val base = ChapterCommentSummary("ihuaben", "话本", "18", "32",
                paragraphSummaries = listOf(ParagraphCommentSummary(0, count = 8, anchorId = "a1")))
            val entry = provider.enrichSummary(base).paragraphSummaries.single()
            assertEquals("他在雨中等了很久，终于看到屋里的灯光。", entry.anchorText)
            assertEquals(listOf(QuoteHeat("终于看到屋里的灯光", 1)), entry.quotes)
            assertEquals("1", server.takeRequest().requestUrl?.queryParameter("page"))
        }
    }

    @Test fun searchesBothPublicBookResultLayouts() = runBlocking {
        MockWebServer().use { server ->
            val provider = IhuabenCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 100L }
            server.enqueue(MockResponse().setBody("""<section class="searchresult">
                <a href="/book/18.html"><img src="//example.com/cover.jpg"></a>
                <a href="/book/18.html">小说</a><p class="text-muted"><a href="/author/10">作者甲</a></p>
                <p class="intro">故事简介</p></section>
                <ul class="booklist"><li><a href="/book/19.html?from=search">另一本</a>
                    <a href="/user/11">作者乙</a></li>
                    <li><a href="/book/x.html">无效</a></li></ul>"""))
            val books = provider.searchBooks("小说").commentValue()
            assertEquals(listOf("18", "19"), books.map { it.bookId })
            assertEquals(listOf("作者甲", "作者乙"), books.map { it.author })
            assertEquals("https://example.com/cover.jpg", books.first().coverUrl)
            assertEquals("故事简介", books.first().intro)
            val search = server.takeRequest()
            assertEquals("/search", search.requestUrl?.encodedPath)
            assertEquals("小说", search.requestUrl?.queryParameter("keyword"))
            assertEquals("1", search.requestUrl?.queryParameter("page"))
            assertEquals("https://www.ihuaben.com/", search.getHeader("Referer"))
        }
    }

    @Test fun readsWrappedAndFlatReviewsAndNormalizesRelativeAvatars() = runBlocking {
        MockWebServer().use { server ->
            val provider = IhuabenCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 100L }
            val rows = JSONArray((1..20).map { index ->
                JSONObject().put("res", JSONObject("""{"id":$index,"nickname":"读者","picUrl":"pic/avatar.jpg",
                    "content":"评论","likeCount":2,"commentCount":4,"createTime":"2025-03-08","top":true}"""))
            })
            val firstPage = JSONObject().put("code", 0).put("data", rows).toString()
            server.enqueue(MockResponse().setBody("<html><p>No chapter links</p></html>"))
            server.enqueue(MockResponse().setBody(firstPage))
            server.enqueue(MockResponse().setBody(firstPage))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":[
                {"id":"21","nickname":"小读者","picUrl":"//example.com/a","content":"末页","likeCount":23},
                {"id":"22","content":" "}
            ]}"""))
            val chapter = provider.getChapters("18").commentValue().single()
            assertEquals("话本全书评论", chapter.title)
            assertEquals(20, provider.getChapterCommentSummary("18", chapter.chapterId).commentValue().bookReviewCount)
            val first = provider.getBookReviews("18").commentValue()
            assertEquals("2", first.nextCursor)
            val review = first.items.first()
            assertEquals("读者", review.author)
            assertEquals("https://piccn.ihuaben.com/pic/avatar.jpg", review.avatarUrl)
            assertEquals(4, review.replyCount)
            assertTrue(review.hasReplies && review.canLoadMoreReplies)
            assertEquals("2025-03-08", review.createdAtText)
            assertTrue(review.isHot)
            val last = provider.getBookReviews("18", first.nextCursor).commentValue()
            assertFalse(last.hasMore)
            assertNull(last.nextCursor)
            assertEquals("https://example.com/a", last.items.single().avatarUrl)
            assertTrue(last.items.single().isHot)
            assertEquals("/book/18.html", server.takeRequest().path)
            for (page in listOf(1, 1, 2)) {
                val request = server.takeRequest()
                assertEquals("/book/comment/getFirstComments?bookId=18&page=$page&size=20", request.path)
                assertEquals("https://www.ihuaben.com/book/18.html", request.getHeader("Referer"))
                assertNull(request.getHeader("Authorization"))
            }
            assertTrue(provider.getBookReviews("18", "-2") is SourceResult.Error)
            server.enqueue(MockResponse().setBody("""{"code":500,"data":[]}"""))
            assertTrue(provider.getBookReviews("18") is SourceResult.Error)
        }
    }

    @Test fun loadsOrderedChaptersAndParagraphsByNativeUrlAndOpaqueAnchor() = runBlocking {
        MockWebServer().use { server ->
            val host = server.url("/")
            val provider = IhuabenCommentProvider(OkHttpClient(), host, host, 0, host)
            server.enqueue(MockResponse().setBody("""<a href="/book/18/52.html">第一章</a>
                <a href="/book/18/56.html?from=toc">第二章</a><a href="/book/18/52.html">重复</a>
                <a href="/book/19/7.html">其他书</a>"""))
            assertEquals(listOf(CommentRemoteChapter("52", "第一章", 0), CommentRemoteChapter("56", "第二章", 1)),
                provider.getChapters("18").commentValue())

            val counts = """{"map":{"0":{"id":"anchor+1/2","count":2,"prominentCosplay":{"content":"热评"}},
                "7":{"id":111,"count":4},"1":{"id":444,"count":0},"extra":{"id":333,"count":8}}}"""
            server.enqueue(MockResponse().setBody(counts))
            server.enqueue(MockResponse().setBody("""{"code":0,"total":25,"data":[]}"""))
            val nativeChapterId = server.url("/book/18/52.html").toString()
            val summary = provider.getChapterCommentSummary("18", nativeChapterId).commentValue()
            assertEquals(25, summary.bookReviewCount)
            assertEquals(nativeChapterId, summary.remoteChapterId)
            assertEquals(listOf(0, 7), summary.paragraphSummaries.map { it.paragraphIndex })
            val first = summary.paragraphSummaries.first()
            assertEquals("anchor+1/2", first.anchorId)
            assertEquals("热评", first.hotPreview)

            val comments = """{"pageUtil":{"totalPageNum":3,"hasNextPage":true,"nextPageNum":3,
                "pageList":[{"id":42,"createTime":"short","marks":{"nickName":"读者","picUrl":"avatar/a.jpg",
                "content":"段评正文","likeCount":3,"createTimeFull":"2026-12-29"}}]}}"""
            server.enqueue(MockResponse().setBody(comments))
            server.enqueue(MockResponse().setBody(counts))
            server.enqueue(MockResponse().setBody(comments))
            val page = provider.getParagraphComments("18", nativeChapterId, 0, first.anchorId, "2").commentValue()
            assertEquals("3", page.nextCursor)
            val item = page.items.single()
            assertEquals(listOf("42", "读者", "段评正文", "2026-12-29", "anchor+1/2"),
                listOf(item.id, item.author, item.content, item.createdAtText, item.paragraphAnchorId))
            assertEquals("https://piccn.ihuaben.com/avatar/a.jpg", item.avatarUrl)
            assertEquals(3, item.likes)
            assertEquals("111", provider.getParagraphComments("18", "52", 7).commentValue().items.single().paragraphAnchorId)

            assertEquals("/book/18.html", server.takeRequest().path)
            val index = server.takeRequest()
            assertEquals("/function/cosplay/getIndexs?bookId=18&chapterId=52", index.path)
            assertEquals("application/json", index.getHeader("Accept"))
            assertEquals("https://www.ihuaben.com/book/18/52.html", index.getHeader("Referer"))
            assertTrue(server.takeRequest().path.orEmpty().startsWith("/book/comment/getFirstComments?"))
            val request = server.takeRequest().requestUrl!!
            assertEquals("/function/cosplay/getCosPlay", request.encodedPath)
            assertEquals("anchor+1/2", request.queryParameter("cosPlayIndexId"))
            assertEquals("50", request.queryParameter("pageSize"))
            assertEquals("2", request.queryParameter("page"))
            assertEquals("/function/cosplay/getIndexs?bookId=18&chapterId=52", server.takeRequest().path)
            assertEquals("111", server.takeRequest().requestUrl?.queryParameter("cosPlayIndexId"))
        }
    }

    @Test fun preservesPartialSummariesAndParsesOnlyTheRequestedReplyCallback() = runBlocking {
        MockWebServer().use { server ->
            val host = server.url("/")
            val provider = IhuabenCommentProvider(OkHttpClient(), host, host, 0, host)
            server.enqueue(MockResponse().setResponseCode(500))
            server.enqueue(MockResponse().setBody("""{"code":0,"total":19,"data":[]}"""))
            assertEquals(19, provider.getChapterCommentSummary("18", "52").commentValue().bookReviewCount)
            server.enqueue(MockResponse().setBody("""{"map":{"0":{"id":1,"count":2}}}"""))
            server.enqueue(MockResponse().setResponseCode(500))
            assertEquals(2, provider.getChapterCommentSummary("18", "52").commentValue().paragraphSummaries.single().count)
            server.enqueue(MockResponse().setBody(""" cb({"pageUtil":{"pageCount":3,"pageList":[{"id":42,"content":"回复 (正文);",
                "likeCount":5,"replyId":41,"marks":{"nickName":"访客","createTimeFull":"2026-12-29"}}]}}); """))
            val replies = provider.getCommentReplies("18", "52", "41", cursor = "2").commentValue()
            assertEquals("3", replies.nextCursor)
            val reply = replies.items.single()
            assertEquals(listOf("42", "回复 (正文);", "访客", "2026-12-29"), listOf(reply.id, reply.content, reply.author, reply.createdAtText))
            assertEquals(5, reply.likes)
            repeat(4) { server.takeRequest() }
            assertEquals("/reply/list?topicId=41&page=2&callback=cb", server.takeRequest().path)
            server.enqueue(MockResponse().setBody("""other({"pageUtil":{"pageList":[]}});"""))
            assertTrue(provider.getCommentReplies("18", "52", "41") is SourceResult.Error)
        }
    }

    @Test fun formatsEpochMillisTimestampsAndSendsDesktopUserAgent() = runBlocking {
        MockWebServer().use { server ->
            val host = server.url("/")
            val provider = IhuabenCommentProvider(OkHttpClient(), host, host, 0, host)
            server.enqueue(MockResponse().setBody("""{"pageUtil":{"pageList":[
                {"id":55,"content":"段评","createTime":1760402713000,"marks":{"nickName":"读者"}}]}}"""))
            val page = provider.getParagraphComments("18", "52", 0, "43166009").commentValue()
            val expected = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
                .format(java.util.Date(1760402713000L))
            assertEquals(expected, page.items.single().createdAtText)
            assertEquals(COMMENT_DESKTOP_USER_AGENT, server.takeRequest().getHeader("User-Agent"))
        }
    }
}
