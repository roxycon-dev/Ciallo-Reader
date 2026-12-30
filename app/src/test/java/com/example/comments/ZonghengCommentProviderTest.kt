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
            assertEquals(COMMENT_DESKTOP_USER_AGENT, server.takeRequest().let {
                assertEquals("/showchapter/42.html", it.path)
                it.getHeader("User-Agent")
            })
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
            assertEquals(COMMENT_DESKTOP_USER_AGENT, codes.getHeader("User-Agent"))
            val chapterReq = server.takeRequest()
            assertEquals("/chapter/42/52.html", chapterReq.path)
            assertEquals(COMMENT_DESKTOP_USER_AGENT, chapterReq.getHeader("User-Agent"))
            val requests = List(6) { server.takeRequest().requestUrl!! }
            assertTrue(requests.all { it.encodedPath == "/api/forums/comments" && it.queryParameter("forumId") == "17" })
            assertEquals(listOf("0", "2", "0", "0", "2", "2"), requests.map { it.queryParameter("commentsType") })
            assertEquals(listOf(null, "opaque-b", null, null, "opaque-b", "opaque-b"), requests.map { it.queryParameter("refParagraphCode") })
            assertEquals(listOf(null, null, null, "88", null, "90"), requests.map { it.queryParameter("lastThreadId") })
        }
    }

    @Test fun fallsBackToBookPageForumIdWhenChapterHtmlOmitsIt() = runBlocking {
        MockWebServer().use { server ->
            val provider = provider(server)
            server.enqueue(MockResponse().setBody("""cb({"data":[{"refParagraphCode":"p1","count":2}]});"""))
            server.enqueue(MockResponse().setBody("""<html><body>stub without forum id</body></html>"""))
            server.enqueue(MockResponse().setBody("""<script>var detailForumsInfoBookId:5668;</script>"""))
            server.enqueue(MockResponse().setBody(feed(89, 0, "Chapter comment", total = 1)))
            server.enqueue(MockResponse().setBody(feed(91, 0, "Paragraph comment", "Quote text")))

            val summary = provider.getChapterCommentSummary("42", "52").commentValue()
            assertEquals(1, summary.chapterCommentCount)
            assertEquals(listOf("p1"), summary.paragraphSummaries.map { it.anchorId })

            assertEquals("/api/forums/paragraphCodes", server.takeRequest().requestUrl?.encodedPath)
            assertEquals("/chapter/42/52.html", server.takeRequest().path)
            val bookReq = server.takeRequest()
            assertEquals("/book/42.html", bookReq.path)
            assertEquals(COMMENT_DESKTOP_USER_AGENT, bookReq.getHeader("User-Agent"))
            val commentsReq = server.takeRequest().requestUrl!!
            assertEquals("/api/forums/comments", commentsReq.encodedPath)
            assertEquals("5668", commentsReq.queryParameter("forumId"))
            assertEquals("5668", server.takeRequest().requestUrl?.queryParameter("forumId"))
        }
    }

    @Test fun loadsPaginatedRepliesAndBookReviewsWithRelativeAvatarsAndDates() = runBlocking {
        MockWebServer().use { server ->
            val provider = provider(server)
            server.enqueue(MockResponse().setBody("""<article data-forumid="5668"><p>正文</p></article>"""))
            server.enqueue(MockResponse().setBody("""{"status":1,"msg":"OK","data":{"postId":33260824,"postList":[
                {"threadId":33260824,"nickName":"甲","beRepliedNickName":"楼主","content":"<p>回复内容</p>",
                 "upvoteNum":5,"createTime":"2020-12-23T12:13:11+08:00"}]}}"""))
            server.enqueue(MockResponse().setBody("""{"status":1,"msg":"OK","data":{"postId":null,"postList":[
                {"threadId":33260825,"nickName":"乙","beRepliedNickName":"","content":"末页回复",
                 "upvoteNum":0,"createTime":"2020-12-24T09:05:00+08:00"}]}}"""))
            server.enqueue(MockResponse().setBody("""cb({"status":1,"data":{"threadNum":12,"mark":"nextMark==",
                "ThreadList":[{"threadId":135768668,"nickName":"丙","title":"书评标题",
                "content":"书评正文<em>!</em>","upvoteNum":25,"postNum":3,"sticky":0,
                "userImgUrl":"/default/image_120_120.gif","createTime":1735732800000}]}});"""))

            val firstReplies = provider.getCommentReplies("42", "52", "30593206").commentValue()
            assertEquals("33260824", firstReplies.nextCursor)
            val reply = firstReplies.items.single()
            assertEquals("甲", reply.author)
            assertEquals("楼主", reply.replyToAuthor)
            assertEquals("回复内容", reply.content)
            assertEquals(5, reply.likes)
            assertEquals("2020-12-23 12:13", reply.createdAtText)

            val secondReplies = provider.getCommentReplies("42", "52", "30593206", cursor = firstReplies.nextCursor).commentValue()
            assertNull(secondReplies.nextCursor)
            assertNull(secondReplies.items.single().replyToAuthor)
            assertEquals("2020-12-24 09:05", secondReplies.items.single().createdAtText)

            val reviews = provider.getBookReviews("42").commentValue()
            assertEquals(12, reviews.totalCount)
            assertTrue(reviews.hasMore)
            assertEquals("nextMark==", reviews.nextCursor)
            val review = reviews.items.single()
            assertEquals("书评标题\n书评正文!", review.content)
            assertEquals("https://static.zongheng.com/userimage/default/image_120_120.gif", review.avatarUrl)
            assertEquals(25, review.likes)
            assertEquals(3, review.replyCount)
            assertTrue(review.isHot && review.hasReplies && review.canLoadMoreReplies)
            assertTrue(Regex("""\d{4}-\d{2}-\d{2}""").matches(review.createdAtText.orEmpty()))

            assertEquals("/chapter/42/52.html", server.takeRequest().path)
            val r1 = server.takeRequest()
            assertEquals("/api/forums/details/postList", r1.requestUrl?.encodedPath)
            assertEquals("5668", r1.requestUrl?.queryParameter("forumId"))
            assertEquals("30593206", r1.requestUrl?.queryParameter("refThreadId"))
            assertEquals("", r1.requestUrl?.queryParameter("postId"))
            assertEquals(COMMENT_DESKTOP_USER_AGENT, r1.getHeader("User-Agent"))
            assertEquals("33260824", server.takeRequest().requestUrl?.queryParameter("postId"))
            val b1 = server.takeRequest()
            assertEquals("/api/forums/postlist", b1.requestUrl?.encodedPath)
            assertEquals("5668", b1.requestUrl?.queryParameter("forumId"))
            assertEquals("0", b1.requestUrl?.queryParameter("forumType"))
            assertEquals(COMMENT_DESKTOP_USER_AGENT, b1.getHeader("User-Agent"))
        }
    }

    private fun provider(server: MockWebServer) = server.url("/").let { host ->
        ZonghengCommentProvider(OkHttpClient(), host, host, host, host, 0)
    }

    private fun feed(thread: Int, next: Int, content: String, quote: String = "", total: Int = 1) =
        """cb({"data":{"lastThreadId":$next,"total":$total,"chapterPost":[{"threadId":$thread,"content":"$content",
             "nickName":"Reader","upvoteNum":4,"createTime":"2026-12-29","postNum":2,"refChapterContent":"$quote"}]}});"""
}
