package com.example.comments

import com.example.source.SourceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.SocketPolicy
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
class QidianCommentProviderTest {
    @Test fun readsOnlyThePublicJsonScriptAndDeduplicatesSearchResults() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0) { 100L }
            server.enqueue(ssr("""{"bookInfo":{"records":[
                {"bid":10,"bName":"剑来","bAuth":"烽火戏诸侯","imgUrl":"//example.com/cover","desc":"简介"},
                {"bid":"10","bName":"重复"},{"bid":"x","bName":"无效"},{"bid":11}
            ]}}"""))
            assertEquals(CommentRemoteBook("qidian", "起点", "10", "剑来", "烽火戏诸侯",
                "https://example.com/cover", "简介"), provider.searchBooks(" 剑/来 ").commentValue().single())
            val request = server.takeRequest()
            assertEquals("/soushu/%E5%89%91%E6%9D%A5.html", request.path)
            assertTrue(request.getHeader("User-Agent").orEmpty().contains("Mobile"))
            assertNull(request.getHeader("Authorization"))
        }
    }

    @Test fun combinesCirclePostsAndBooklistsInACachedSinglePage() = runBlocking {
        MockWebServer().use { server ->
            var now = 100L
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0) { now }
            server.enqueue(ssr("""{
                "seoBookCirclePost":{"bookCirclePostCount":123,"bookCirclePostList":[
                    {"postId":1,"userName":"甲","headIcon":"//example.com/avatar","title":" 标题 ",
                        "circleReviewDesc":" 正文 ","postCount":4,"isJINGHUA":1,"starCount":5,"createTime":1735732800},
                    {"postId":2,"userName":"乙","title":"短标题","circleReviewDesc":"包含短标题",
                        "starCount":8,"createTime":1735732800000},
                    {"postId":1,"title":"重复"},{"postId":3,"title":" "}
                ]},
                "seoBookList":[
                    {"name":"夜读","authorName":"丙","authorHeadImg":"//example.com/list",
                        "description":" 荐语 ","desc":"旧荐语","collectCount":103},
                    {"name":"夜读","authorName":"丙","authorHeadImg":"//example.com/list","desc":"荐语","collectCount":103}
                ]
            }"""))
            server.enqueue(MockResponse().setResponseCode(404))
            val chapter = provider.getChapters("10").commentValue().single()
            assertEquals(CommentRemoteChapter(QidianCommentProvider.BOOK_CHAPTER_ID, "书友圈", 0), chapter)
            assertEquals(123, provider.getChapterCommentSummary("10", chapter.chapterId).commentValue().bookReviewCount)
            val page = provider.getBookReviews("10").commentValue()
            assertEquals(123, page.totalCount)
            assertFalse(page.hasMore)
            val (post, other, booklist) = page.items
            assertEquals(listOf("1", "2", "booklist:0:${"夜读".hashCode()}"), page.items.map { it.id })
            assertEquals("标题\n正文", post.content)
            assertEquals("包含短标题", other.content)
            assertEquals("https://example.com/avatar", post.avatarUrl)
            assertEquals(4, post.replyCount)
            assertEquals(10, post.ratingOutOfTen)
            assertTrue(post.isHot)
            assertNotNull(post.createdAtText)
            assertEquals(post.createdAtText, other.createdAtText)
            assertNull(other.ratingOutOfTen)
            assertEquals("【书单推荐 · 夜读】\n荐语", booklist.content)
            assertEquals("丙", booklist.author)
            assertEquals("https://example.com/list", booklist.avatarUrl)
            assertEquals(103, booklist.likes)
            assertTrue(booklist.isHot)
            assertTrue(provider.getBookReviews("10", "2").commentValue().items.isEmpty())
            assertTrue(provider.getChapters("0") is SourceResult.Error)
            assertEquals(2, server.requestCount)
            assertEquals("/book/10/", server.takeRequest().path)
            assertEquals("/book/10/catalog/", server.takeRequest().path)
            now += 15 * 60_000L
            server.enqueue(ssr("""{"seoBookCirclePost":{"bookCirclePostCount":0}}"""))
            assertEquals(0, provider.getBookReviews("10").commentValue().totalCount)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun guestCatalogIncludesVipAndBootstrapsParagraphAndChapterReviewRequests() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0) { 100L }
            server.enqueue(ssr("""{"seoBookCirclePost":{"bookCirclePostCount":40}}""")
                .addHeader("Set-Cookie", "_csrfToken=guest-token; Path=/")
                .addHeader("Set-Cookie", "guest=session; Path=/"))
            server.enqueue(json("""{"data":{"vs":[{"vN":"免费卷","cs":[{"id":31,"cN":"第一章 风","sS":1}]},
                {"vN":"VIP卷","cs":[{"id":"32","cN":"第二章 雨","sS":2},{"id":31,"cN":"重复"},
                    {"id":"x","cN":"无效"},{"id":33}]}]}}"""))
            server.enqueue(json("""{"code":0,"data":{"list":[
                {"paragraphId":-1,"textCount":18},{"paragraphId":1,"textCount":5},
                {"paragraphId":2,"textCount":2},{"paragraphId":3,"textCount":4},
                {"paragraphId":4,"textCount":0},{"paragraphId":0,"textCount":9}]}}"""))
            repeat(4) {
                server.enqueue(json("""{"code":0,"data":{"total":21,"list":[
                    {"reviewId":101,"nickName":"读者","avatar":"//example.com/a","content":"好看",
                    "quoteContent":"原文","likeCount":5,"essenceStatus":0,"authorLike":true,
                    "authorReview":1,"createTime":1735732800000}]}}"""))
            }

            val chapters = provider.getChapters("10").commentValue()
            assertEquals(listOf(CommentRemoteChapter("31", "第一章 风", 0), CommentRemoteChapter("32", "第二章 雨", 1)), chapters)
            val summary = provider.getChapterCommentSummary("10", chapters.last().chapterId).commentValue()
            assertEquals(40, summary.bookReviewCount)
            assertEquals(18, summary.chapterCommentCount)
            assertEquals(listOf(ParagraphCommentSummary(0, null, 5, "1"),
                ParagraphCommentSummary(1, null, 2, "2"), ParagraphCommentSummary(2, null, 4, "3")), summary.paragraphSummaries)
            val paragraph = provider.getParagraphComments("10", "32", 5, "1").commentValue()
            val chapter = provider.getChapterComments("10", "32").commentValue()
            assertEquals("2", paragraph.nextCursor)
            assertEquals("2", chapter.nextCursor)
            assertFalse(provider.getParagraphComments("10", "32", 0, cursor = paragraph.nextCursor).commentValue().hasMore)
            assertFalse(provider.getChapterComments("10", "32", chapter.nextCursor).commentValue().hasMore)
            val item = paragraph.items.single()
            assertEquals("原文", item.quoteText)
            assertEquals("https://example.com/a", item.avatarUrl)
            assertEquals("1", item.paragraphAnchorId)
            assertEquals("-1", chapter.items.single().paragraphAnchorId)
            assertEquals(5, item.likes)
            assertTrue(item.isHot && item.isAuthor)
            assertNotNull(item.createdAtText)
            val paths = listOf("/book/10/", "/majax/book/category", "/majax/chapterReview/reviewSummary") +
                List(4) { "/majax/chapterReview/reviewList" }
            val requests = paths.map { path ->
                requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)).also { assertEquals(path, it.requestUrl?.encodedPath) }
            }
            val catalog = requests[1]
            assertEquals(server.url("/book/10/catalog/").toString(), catalog.getHeader("Referer"))
            assertEquals("10", catalog.requestUrl?.queryParameter("bookId"))
            for (request in requests.drop(1)) {
                assertEquals("guest-token", request.requestUrl?.queryParameter("_csrfToken"))
                assertEquals("_csrfToken=guest-token; guest=session", request.getHeader("Cookie"))
                assertEquals("application/json", request.getHeader("Accept"))
            }
            assertTrue(requests.drop(2).all { it.getHeader("Referer") == server.url("/chapter/10/32/").toString() })
            assertEquals(listOf("1", "-1", "1", "-1"), requests.drop(3).map { it.requestUrl?.queryParameter("paragraphId") })
            assertEquals(listOf("1", "1", "2", "2"), requests.drop(3).map { it.requestUrl?.queryParameter("page") })
            assertTrue(requests.drop(3).all { it.requestUrl?.queryParameter("pageSize") == "20" })
            assertEquals(paths.size, server.requestCount)
        }
    }

    @Test fun refreshesRejectedCatalogCsrfFromBookPageAndRetriesWithUserCookies() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0,
                readCookies = { "ywguid=123; ywkey=user; _csrfToken=old" }) { 100L }
            server.enqueue(json("""{"code":403,"message":"CSRF"}"""))
            server.enqueue(ssr("{}").addHeader("Set-Cookie", "_csrfToken=fresh; Path=/"))
            val catalog = """{"code":0,"data":{"vs":[{"cs":[{"id":31,"cN":"第一章 风"}]}]}}"""
            server.enqueue(json(catalog + " ".repeat(3 * 1024 * 1024)))

            assertEquals(listOf(CommentRemoteChapter("31", "第一章 风", 0)), provider.getChapters("10").commentValue())
            assertEquals(3, server.requestCount)
            val initial = server.takeRequest()
            assertEquals("/majax/book/category", initial.requestUrl?.encodedPath)
            assertEquals("old", initial.requestUrl?.queryParameter("_csrfToken"))
            val bootstrap = server.takeRequest()
            assertEquals("/book/10/", bootstrap.path)
            assertEquals("ywguid=123; ywkey=user", bootstrap.getHeader("Cookie"))
            val retry = server.takeRequest()
            assertEquals("/majax/book/category", retry.requestUrl?.encodedPath)
            assertEquals("fresh", retry.requestUrl?.queryParameter("_csrfToken"))
            assertEquals("ywguid=123; ywkey=user; _csrfToken=fresh", retry.getHeader("Cookie"))
        }
    }

    @Test fun fallsBackToLargeHtmlCatalogWhenJsonRequestFails() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0) { 100L }
            server.enqueue(ssr("{}").addHeader("Set-Cookie", "_csrfToken=guest-token; Path=/"))
            server.enqueue(MockResponse().setResponseCode(403))
            server.enqueue(ssr("""{"vs":[{"cs":[{"id":31,"cN":"第一章 风"},{"id":32,"cN":"第二章 雨"}]}]}""",
                htmlPrefix = "<!--${"x".repeat(3 * 1024 * 1024)}-->"))

            assertEquals(listOf(CommentRemoteChapter("31", "第一章 风", 0), CommentRemoteChapter("32", "第二章 雨", 1)),
                provider.getChapters("10").commentValue())
            assertEquals(3, server.requestCount)
            assertEquals("/book/10/", server.takeRequest().path)
            assertEquals("/majax/book/category", server.takeRequest().requestUrl?.encodedPath)
            assertEquals("/book/10/catalog/", server.takeRequest().path)
        }
    }

    @Test fun reloadsRejectedLoginCsrfOnceAndKeepsBookReviewsAvailableSeparately() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0,
                readCookies = { "ywguid=123; ywkey=user; _csrfToken=old" }) { 100L }
            server.enqueue(json("""{"code":403,"message":"CSRF"}"""))
            server.enqueue(MockResponse().setBody("<html></html>").addHeader("Set-Cookie", "_csrfToken=fresh; Path=/"))
            server.enqueue(json("""{"code":-1}"""))
            server.enqueue(ssr("""{"seoBookCirclePost":{"bookCirclePostCount":5}}"""))
            assertTrue(provider.getChapterCommentSummary("10", "32") is com.example.source.SourceResult.Error)
            assertEquals(5, provider.getBookReviews("10").commentValue().totalCount)
            assertEquals("old", server.takeRequest().requestUrl?.queryParameter("_csrfToken"))
            val bootstrap = server.takeRequest()
            assertEquals("/book/10/", bootstrap.path)
            assertEquals("ywguid=123; ywkey=user", bootstrap.getHeader("Cookie"))
            val retry = server.takeRequest()
            assertEquals("fresh", retry.requestUrl?.queryParameter("_csrfToken"))
            assertEquals("ywguid=123; ywkey=user; _csrfToken=fresh", retry.getHeader("Cookie"))
            assertEquals("/book/10/", server.takeRequest().path)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun phaseAUsesOnlySummaryAndPhaseBGroupsAndCachesGenuineQuotes() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0,
                readCookies = { "_csrfToken=guest" }) { 100L }
            server.enqueue(json("""{"code":0,"data":{"list":[{"paragraphId":1,"textCount":25}]}}"""))
            val first = provider.getChapterCommentSummary("10", "32").commentValue()
            assertEquals(1, server.requestCount)
            assertNull(first.paragraphSummaries.single().anchorText)
            server.enqueue(json("""{"code":0,"data":{"list":[
                {"reviewId":1,"content":"a","quoteContent":"The original sentence is quite long."},
                {"reviewId":2,"content":"b","quoteContent":"original sentence","avatar":"//example.com/a"},
                {"reviewId":3,"content":"c","quoteContent":"Ｏriginal sentence","avatar":"//example.com/b"},
                {"reviewId":4,"content":"d","quoteContent":"The original sentence is quite long"}
            ]}}"""))
            val second = provider.enrichSummary(first).paragraphSummaries.single()
            assertEquals("The original sentence is quite long.", second.anchorText)
            assertEquals(listOf(QuoteHeat("original sentence", 2, listOf("https://example.com/a",
                "https://example.com/b"))), second.quotes)
            assertEquals(second, provider.enrichSummary(first).paragraphSummaries.single())
            assertEquals(2, server.requestCount)
            server.takeRequest()
            val request = server.takeRequest().requestUrl!!
            assertEquals("1", request.queryParameter("page"))
            assertEquals("20", request.queryParameter("pageSize"))
        }
    }

    @Test fun cancellationStopsEnrichmentAndDoesNotCacheAnIncompletePage() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0,
                readCookies = { "_csrfToken=guest" }) { 100L }
            val first = ChapterCommentSummary("qidian", "起点", "10", "32",
                paragraphSummaries = listOf(ParagraphCommentSummary(0, count = 8, anchorId = "1")))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val enrichment = async(Dispatchers.Default) { provider.enrichSummary(first) }
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            withTimeout(1_000) { enrichment.cancelAndJoin() }
            assertTrue(enrichment.isCancelled)
            server.enqueue(json("""{"code":0,"data":{"list":[
                {"reviewId":1,"content":"comment","quoteContent":"The next visit has a complete quote."}
            ]}}"""))
            val recovered = provider.enrichSummary(first)
            assertNotNull(recovered.paragraphSummaries.single().anchorText)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun expiredLoginFallsBackToGuestSummaryAndMarksTheSessionStale() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0,
                readCookies = { "ywguid=123; ywkey=expired; _csrfToken=old" }) { 100L }
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(ssr("{}").addHeader("Set-Cookie", "_csrfToken=guest; Path=/"))
            server.enqueue(json("""{"code":0,"data":{"list":[{"paragraphId":1,"textCount":5}]}}"""))
            val summary = provider.getChapterCommentSummary("10", "32").commentValue()
            assertTrue(summary.sessionStale)
            assertEquals(5, summary.paragraphSummaries.single().count)
            assertNotNull(server.takeRequest().getHeader("Cookie"))
            assertNull(server.takeRequest().getHeader("Cookie"))
            assertEquals("_csrfToken=guest", server.takeRequest().getHeader("Cookie"))
        }
    }

    @Test fun emptyQuoteFieldsUseVerifiedFreeChapterTextWithoutCreatingSpans() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0,
                readCookies = { "_csrfToken=guest" }) { 100L }
            server.enqueue(json("""{"code":0,"data":{"list":[
                {"reviewId":1,"content":"读者评论","quoteContent":""}
            ]}}"""))
            server.enqueue(ssr("""{"chapterInfo":{"chapterId":"32","price":0}}""",
                htmlPrefix = """<div id="c-32"><p>公开的正文段落</p></div>"""))
            val summary = ChapterCommentSummary("qidian", "起点", "10", "32",
                paragraphSummaries = listOf(ParagraphCommentSummary(0, count = 8, anchorId = "1")))
            val entry = provider.enrichSummary(summary).paragraphSummaries.single()
            assertEquals("公开的正文段落", entry.anchorText)
            assertTrue(entry.quotes.isEmpty())
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun parsesInlineRepliesAndUsesServerReportedPageSize() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0,
                readCookies = { "_csrfToken=guest" }) { 100L }
            server.enqueue(json("""{"code":0,"data":{"size":10,"total":15,"list":[
                {"reviewId":"1","nickName":"甲","content":"主评","rootReviewReplyCount":66,"createTime":1735732800000,
                 "replyList":[
                   {"reviewId":"11","nickName":"乙","quoteNickName":"甲","content":"回复一","likeCount":3,"createTime":1735732800000},
                   {"reviewId":"12","nickName":"丙","quoteNickName":"","content":"回复二","likeCount":0,"createTime":1735732800000},
                   {"reviewId":"11","nickName":"乙","content":"重复回复"}
                 ]}]}}"""))
            server.enqueue(json("""{"code":0,"data":{"size":5,"total":15,"list":[
                {"reviewId":"2","nickName":"丁","content":"第二页"}]}}"""))
            server.enqueue(json("""{"code":0,"data":{"size":12,"total":12,"list":[
                {"reviewId":"3","nickName":"戊","content":"仅一页"}]}}"""))

            val p1 = provider.getParagraphComments("10", "32", 0, "1").commentValue()
            assertTrue(p1.hasMore)
            assertEquals("2", p1.nextCursor)
            val item = p1.items.single()
            assertEquals(66, item.replyCount)
            assertTrue(item.hasReplies)
            assertFalse(item.canLoadMoreReplies)
            assertEquals(2, item.replies.size)
            assertEquals("甲", item.replies[0].replyToAuthor)
            assertEquals(3, item.replies[0].likes)
            assertNull(item.replies[1].replyToAuthor)

            val p2 = provider.getParagraphComments("10", "32", 0, "1", p1.nextCursor).commentValue()
            assertFalse(p2.hasMore)
            assertNull(p2.nextCursor)

            val singlePage = provider.getParagraphComments("10", "32", 1, "2").commentValue()
            assertFalse(singlePage.hasMore)
            assertNull(singlePage.nextCursor)
        }
    }

    private fun json(body: String) = MockResponse().setBody(body).setHeader("Content-Type", "application/json")

    private fun ssr(pageData: String, htmlPrefix: String = "") = MockResponse().setBody(htmlPrefix + """
        <script>window.unrelated = true;</script>
        <script id="vite-plugin-ssr_pageContext" type="application/json">
            {"pageContext":{"pageProps":{"pageData":$pageData}}}
        </script>
    """.trimIndent())
}
