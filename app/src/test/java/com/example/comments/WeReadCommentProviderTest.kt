package com.example.comments

import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class WeReadCommentProviderTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun webSessionLoadsChaptersThoughtsInParagraphOrderRepliesAndBookReviews() = runBlocking {
        MockWebServer().use { server ->
            val cookies = "wr_vid=7; wr_skey=session"
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"),
                server.url("/"), 0, readCookies = { cookies }) { 10_000L }
            server.json("""{"data":[{"updated":[{"chapterUid":12,"chapterIdx":1,"title":"第一章 雨"}]}]}""")
            server.json(publicWeReadBookmarks)
            server.json("""{"reviews":[{"review":{"reviewId":"thought","likesCount":3,"commentsCount":2,
                "review":{"chapterUid":12,"abstract":"深夜下起了雨","content":"很有画面感",
                "author":{"name":"小雨","avatar":"https://example.com/avatar"}}}}]}""")
            val firstReviews = """{"reviews":[{"idx":20,"review":{"reviewId":"book-review",
                "content":"整本书的评论","author":{"name":"读者"}}}],
                "reviewsCnt":21,"reviewsHasMore":true,"synckey":9}"""
            server.json(firstReviews)
            server.json("""{"comments":[{"comment":{"commentId":"reply","author":{"name":"小明"},"content":"同感",
                "createTime":1735732800,"likesCount":2},"replyAuthor":{"name":"小雨"}}]}""")
            server.json(firstReviews)
            server.json("""{"reviews":[{"reviewId":"last","content":"末页"}],"reviewsCnt":21}""")

            assertTrue(provider.isWebLoggedIn())
            assertEquals(listOf(CommentRemoteChapter("12", "第一章 雨", 1)), provider.getChapters("b123").commentValue())
            val summary = provider.getChapterCommentSummary("b123", "12").commentValue()
            assertEquals(21, summary.bookReviewCount)
            assertEquals(listOf("thought", "mark"), summary.paragraphSummaries.map { it.anchorId })
            val thought = summary.quotedComments.single()
            assertEquals("深夜下起了雨", thought.quoteText)
            assertEquals("很有画面感", thought.content)
            assertEquals("小雨", thought.author)
            assertEquals(3, thought.likes)
            assertTrue(thought.canLoadMoreReplies)
            val anchors = CommentMatcher.anchorParagraphs(listOf("终于，深夜下起了雨。"), summary, false)
            val bundle = ChapterCommentUiBundle(summary, anchors)
            val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
                CommentCacheStore(directory.root.resolve("cache.json")), listOf(provider))
            assertEquals(listOf("thought", "mark"), repository.loadParagraphComments(bundle, 0).commentValue().items.map { it.id })
            val reply = repository.loadCommentReplies(bundle, thought.id).commentValue().items.single()
            assertEquals("小明", reply.author)
            assertEquals("小雨", reply.replyToAuthor)
            assertEquals("同感", reply.content)
            assertEquals(2, reply.likes)
            assertNotNull(reply.createdAtText)
            val page = repository.loadBookReviews(bundle).commentValue()
            assertEquals("20:9", page.nextCursor)
            assertEquals("整本书的评论", page.items.single().content)
            assertEquals("last", repository.loadBookReviews(bundle, page.nextCursor).commentValue().items.single().id)

            val requests = List(7) { requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)) }
            assertEquals("/web/book/chapterInfos", requests[0].path)
            assertEquals("POST", requests[0].method)
            assertEquals("b123", JSONObject(requests[0].body.readUtf8()).getJSONArray("bookIds").getString(0))
            assertEquals("12", requests[1].requestUrl?.queryParameter("chapterUid"))
            assertEquals("8", requests[2].requestUrl?.queryParameter("listType"))
            assertEquals("12", requests[2].requestUrl?.queryParameter("chapterUid"))
            assertEquals("/web/review/single?reviewId=thought&commentsCount=20&synckey=0", requests[4].path)
            assertEquals("/web/review/list/best?bookId=b123&count=20&maxIdx=20&synckey=9", requests.last().path)
            assertTrue(requests.all { it.getHeader("Cookie") == cookies })
            assertTrue(requests.all { it.getHeader("Referer") == server.url("/web/reader/b123").toString() })
            assertEquals(server.url("/").toString().trimEnd('/'), requests[0].getHeader("Origin"))
        }
    }

    @Test fun expiredWebSessionFallsBackToGuestChaptersHighlightsAndReviews() = runBlocking {
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"),
                server.url("/"), 0, readCookies = { "wr_vid=7; wr_skey=expired" }) { 10_000L }
            server.json("""{"errcode":-2012}""")
            server.json(publicWeReadBookmarks)
            server.enqueue(MockResponse().setBody(publicWeReadDetail))
            server.json(publicWeReadBookmarks)
            server.json("""{"errcode":-2010}""")
            server.json("""{"errcode":-2012}""")
            val bookId = "b123|publicToken"
            assertEquals(listOf("public", "12"), provider.getChapters(bookId).commentValue().map { it.chapterId })
            val summary = provider.getChapterCommentSummary(bookId, "12").commentValue()
            assertNull(summary.notice)
            assertTrue(summary.sessionStale)
            assertEquals("mark", summary.highlights.single().id)
            assertTrue(summary.quotedComments.isEmpty())
            assertEquals("长评", provider.getBookReviews(bookId).commentValue().items.single().content)
            val requests = List(6) { requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)) }
            assertNull(requests[1].getHeader("Cookie"))
            assertNull(requests[2].getHeader("Cookie"))
            assertEquals(listOf("/web/book/chapterInfos", "/web/book/bestbookmarks", "/book-detail",
                "/web/book/bestbookmarks", "/web/review/list", "/web/review/list/best"), requests.map { it.requestUrl?.encodedPath })
        }
    }

    @Test fun emptyChapterThoughtListFallsBackToQuotedReviewsForTheSameChapter() = runBlocking {
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"),
                server.url("/"), 0, readCookies = { "wr_vid=7; wr_skey=session" }) { 10_000L }
            server.json(publicWeReadBookmarks)
            server.json("""{"reviews":[]}""")
            server.json("""{"reviews":[
                {"reviewId":"right","chapterUid":12,"markText":"深夜下起了雨","content":"这句写得真好"},
                {"reviewId":"wrong","chapterUid":3,"abstract":"别章","content":"别章想法"},
                {"reviewId":"unquoted","chapterUid":12,"content":"没有引用"}]}""")
            server.json("""{"reviews":[]}""")
            val summary = provider.getChapterCommentSummary("b123", "12").commentValue()
            assertEquals("right", summary.quotedComments.single().id)
            val requests = List(4) { requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)) }
            assertEquals("4", requests[2].requestUrl?.queryParameter("listType"))
            assertEquals("0", requests[2].requestUrl?.queryParameter("mine"))
            assertEquals("2", requests[2].requestUrl?.queryParameter("listMode"))
        }
    }

    @Test fun publicSearchAndSnapshotProvideHighlightsAndSelectedReviewsWithoutKey() = runBlocking {
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/api/agent/gateway"),
                webHost = server.url("/"), minimumIntervalMs = 0, clock = { 10_000L })
            server.json(publicWeReadSearch)
            val marks = JSONArray().apply {
                repeat(100) { index ->
                    put(JSONObject().put("bookmarkId", "mark-$index").put("chapterUid", if (index == 99) 12 else 1)
                        .put("markText", if (index == 99) "深夜下起了雨" else "句子 $index")
                        .put("totalCount", if (index == 99) 52 else 2669 - index)
                        .put("users", JSONArray("""[{"avatar":"https://example.com/a"},{"avatar":" "},
                            {"avatar":"https://example.com/b"},{"avatar":"https://example.com/c"},
                            {"avatar":"https://example.com/d"}]""")))
                }
            }
            server.json(JSONObject().put("bestBookMarks", JSONObject().put("items", marks).put("chapters", JSONArray("""[
                {"bookId":"b123","chapterUid":1,"chapterIdx":1,"title":"八百年后"},
                {"bookId":"b123","chapterUid":12,"chapterIdx":2,"title":"绯红"},
                {"bookId":"b123","chapterUid":17,"chapterIdx":3,"title":"孟川和云青萍"}
            ]"""))).toString())
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(publicWeReadDetail))

            val book = provider.searchBooks("长夜").commentValue().single()
            assertEquals("b123|publicToken", book.bookId)
            val chapters = provider.getChapters(book.bookId).commentValue()
            val anchor = chapters.first()
            assertEquals(CommentRemoteChapter("public", "全书热门划线与书评", 0), anchor)
            assertEquals(listOf("public", "1", "12", "17"), chapters.map { it.chapterId })
            assertEquals("1", CommentMatcher.alignChapter(9, "第一章 八百年后", chapters.drop(1),
                allowPositionFallback = false)?.chapterId)
            val chapter = provider.getBookHighlightsAndReviews(book.bookId, "第二章 绯红", 8).commentValue()
            assertEquals("12", chapter.remoteChapterId)
            assertEquals("深夜下起了雨", chapter.highlights.first().quoteText)
            assertEquals(listOf("https://example.com/a", "https://example.com/b", "https://example.com/c", "https://example.com/d"),
                chapter.highlights.first().highlightAvatars)
            assertEquals(101, chapter.highlights.map { it.id }.distinct().size)
            assertEquals(52, chapter.paragraphSummaries.first().count)
            assertEquals(chapter.highlights.first().highlightAvatars, chapter.paragraphSummaries.first().quotes.single().avatars)
            assertEquals(106215, chapter.bookReviewCount)
            val anchored = CommentMatcher.anchorParagraphs(listOf("终于，深夜下起了雨。"), chapter, false)
            assertEquals("深夜下起了雨", "终于，深夜下起了雨。".substring(anchored.getValue(0).highlightRanges.single()))
            val withoutLocalHighlights = provider.getChapterCommentSummary(book.bookId, "17").commentValue()
            assertEquals(101, withoutLocalHighlights.paragraphSummaries.size)
            assertEquals(101, withoutLocalHighlights.highlights.size)
            val public = provider.getChapterCommentSummary(book.bookId, anchor.chapterId).commentValue()
            assertEquals(101, public.paragraphSummaries.size)
            assertEquals(101, public.highlights.size)
            val page = provider.getBookReviews(book.bookId).commentValue()
            assertEquals("长评", page.items.single().content)
            assertEquals(106215, page.totalCount)
            assertFalse(page.hasMore)

            val search = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            val bookmarks = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            val detail = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/api/store/search", search.requestUrl?.encodedPath)
            assertEquals("长夜", search.requestUrl?.queryParameter("keyword"))
            assertEquals("/book-detail?type=1&v=publicToken", detail.path)
            assertEquals("/web/book/bestbookmarks?bookId=b123&maxIdx=0&count=100", bookmarks.path)
            for (request in listOf(search, bookmarks, detail)) {
                assertEquals("GET", request.method)
                assertNull(request.getHeader("Authorization"))
                assertNull(request.getHeader("Cookie"))
            }
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun publicSnapshotAcceptsMinifiedNuxtLiteralsWithoutKey() = runBlocking {
        val html = """<script>window.__NUXT__=(function(a,b,c){return {data:[{
            bookInfo:{unitPrice:.05,adjustment:a,discount:+.5,flags:[!0,b,c]},
            bestBookMarks:{items:[{bookmarkId:"mark",markText:"深夜下起了雨",totalCount:52}]},
            reviewData:{reviewsCnt:106215,reviews:[{review:{reviewId:"review-id",
                review:{content:"长评",author:{name:"读者"}}}}]}
        }]}}(-.25,!1,void 0));</script>"""
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/api/agent/gateway"),
                webHost = server.url("/"), minimumIntervalMs = 0, clock = { 10_000L })
            server.enqueue(MockResponse().setResponseCode(403))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(html))

            val bookId = "b123|publicToken"
            val highlight = provider.getBookHighlightsAndReviews(bookId, "第一章", 0)
                .commentValue().highlights.single()
            assertEquals("深夜下起了雨", highlight.quoteText)
            assertEquals(52, highlight.likes)
            assertTrue(highlight.isHot)
            val page = provider.getBookReviews(bookId).commentValue()
            assertEquals("长评", page.items.single().content)
            assertEquals(106215, page.totalCount)
            assertEquals("/web/book/bestbookmarks", server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl?.encodedPath)
            val request = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/book-detail?type=1&v=publicToken", request.path)
            assertNull(request.getHeader("Authorization"))
            assertEquals(2, server.requestCount)
        }

        val book = requireNotNull(WeReadNuxtParser.parseState(html)).getJSONArray("data")
            .getJSONObject(0).getJSONObject("bookInfo")
        assertEquals(0.05, book.getDouble("unitPrice"), 0.0)
        assertEquals(-0.25, book.getDouble("adjustment"), 0.0)
        assertEquals(0.5, book.getDouble("discount"), 0.0)
        val flags = book.getJSONArray("flags")
        assertTrue(flags.getBoolean(0))
        assertFalse(flags.getBoolean(1))
        assertTrue(flags.isNull(2))
    }

    @Test fun publicHighlightsStillLoadWithoutDetailOrAToken() = runBlocking {
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"), server.url("/"), 0) { 10_000L }
            for (book in listOf("648963|unavailable", "648963")) {
                if ('|' in book) {
                    server.json(publicWeReadBookmarks)
                    server.enqueue(MockResponse().setResponseCode(503))
                }
                val chapter = provider.getChapterCommentSummary(book, "12").commentValue()
                assertEquals("深夜下起了雨", chapter.highlights.single().content)
                assertEquals(0, chapter.bookReviewCount)
            }
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun gatewayUsesBearerFlatParametersAndOfficialResponseShapes() = runBlocking {
        MockWebServer().use { server ->
            val provider = provider(server)
            server.json("""{"apis":[{"name":"/store/search"}]}""")
            assertEquals(true, provider.validateKey(" wrk-validation ").commentValue())
            request(server, "/_list", "wrk-validation")

            server.json("""{"data":{"results":[{"scope":17,"books":[{"bookInfo":{
                "bookId":"b123","title":"长夜","author":"作者","cover":"https://example.com/cover","intro":"简介"}}]},
                {"scope":14,"books":[{"bookInfo":{"bookId":"audio","title":"有声版"}}]}]}}""")
            val books = provider.searchBooks("长夜").commentValue()
            assertEquals(listOf(CommentRemoteBook("weread", "微信读书", "b123", "长夜", "作者",
                "https://example.com/cover", "简介")), books)
            val search = request(server, "/store/search")
            assertEquals("长夜", search.getString("keyword"))
            assertEquals(0, search.getInt("scope"))
            assertTrue(search.getString("context").contains("长夜"))
            assertFalse(search.has("params"))

            server.json("""{"chapters":[{"chapterUid":12,"chapterIdx":4,"title":"第十二章 雨夜"}]}""")
            server.json("""{"items":[{"bookmarkId":"mark","chapterUid":12,"markText":"深夜下起了雨","totalCount":8},
                {"bookmarkId":"foreign","chapterUid":321,"markText":"别章","totalCount":99}]}""")
            server.json(reviews)
            val chapter = provider.getBookHighlightsAndReviews("b123", "Chapter 12 雨夜", 0).commentValue()
            assertEquals("12", chapter.remoteChapterId)
            assertEquals(listOf("mark", "foreign"), chapter.paragraphSummaries.map { it.anchorId })
            assertTrue(chapter.paragraphSummaries.last().exactQuoteOnly)
            assertEquals("mark", chapter.highlights.first().id)
            assertEquals(8, chapter.highlights.first().likes)
            assertEquals(36, chapter.bookReviewCount)
            assertEquals("b123", request(server, "/book/chapterinfo").getString("bookId"))
            val marks = request(server, "/book/bestbookmarks")
            assertEquals(12, marks.getInt("chapterUid"))
            assertEquals("b123", marks.getString("bookId"))
            assertEquals(0, request(server, "/review/list").getInt("maxIdx"))
        }
    }

    @Test fun emptyAlignedChapterUsesNearbyAndExactGlobalQuotesFromOnePersistedGuestFetch() = runBlocking {
        MockWebServer().use { server ->
            val cacheFile = directory.root.resolve("guest-bookmarks.json")
            fun provider() = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"),
                server.url("/"), 0, dataCache = CommentCacheStore(cacheFile)) { 10_000L }
            server.json("""{"bestBookMarks":{"chapters":[
                {"chapterUid":21,"chapterIdx":1,"title":"第一章"},
                {"chapterUid":12,"chapterIdx":10,"title":"第十章"},
                {"chapterUid":13,"chapterIdx":11,"title":"第十一章"}],"items":[
                {"bookmarkId":"other","chapterUid":21,"markText":"雨后的深夜里看见了月亮","totalCount":6},
                {"bookmarkId":"near","chapterUid":13,"markText":"他终于听见屋外的脚步声","totalCount":9},
                {"bookmarkId":"short","chapterUid":21,"markText":"脚步声","totalCount":16}
            ]}}""")
            val provider = provider()
            assertTrue(provider.getChapters("b123").commentValue().any { it.chapterId == "12" })
            val body = listOf("有一天，他终于听见屋外的脚步声。", "雨后的深夜里看见了月亮。")
            val summary = provider.getChapterCommentSummary("b123", "12").commentValue()
            val anchored = CommentMatcher.anchorParagraphsDetailed(body, summary, false)
            assertEquals(listOf(9, 6), anchored.anchored.values.map { it.totalCount })
            assertEquals(listOf("short"), anchored.unanchored.map { it.anchorId })
            assertEquals(listOf("near", "other", "short"), summary.highlights.map { it.id })
            val public = provider().getChapterCommentSummary("b123", "public").commentValue()
            assertEquals(3, public.paragraphSummaries.size)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun includesUnlistedBookWithPublicReviewsAndPrefersCataloguedDuplicates() = runBlocking {
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/api/agent/gateway"),
                webHost = server.url("/"), minimumIntervalMs = 0, clock = { 10_000L })
            server.json("""{"results":[
                {"scope":3,"type":3,"books":[
                    {"bookInfo":{"bookId":"490081","title":"蛊真人","author":"蛊真人",
                        "deepLink":"https://weread.qq.com/book-detail?type=1&v=ca232fc0577a61ca2b08758"}},
                    {"bookInfo":{"bookId":"23607299","title":"无限血核（待上架）",
                        "deepLink":"https://weread.qq.com/book-detail?type=1&v=unlisted"}}]},
                {"scope":16,"type":2,"books":[{"bookInfo":{"bookId":"23607299","title":"无限血核","author":"蛊真人",
                    "deepLink":"https://weread.qq.com/book-detail?type=1&v=catalogued"}}]},
                {"scope":14,"books":[{"bookInfo":{"bookId":"audio","title":"有声版"}}]}
            ]}""")
            server.json("""{"bestBookMarks":{"items":[]}}""")
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(publicWeReadDetail))

            val books = provider.searchBooks("蛊真人").commentValue()
            assertEquals(listOf("23607299|catalogued", "490081|ca232fc0577a61ca2b08758"), books.map { it.bookId })
            val match = requireNotNull(CommentMatcher.chooseBook("蛊真人", "蛊真人", books))
            assertEquals("蛊真人", match.title)
            assertEquals("长评", provider.getBookReviews(match.bookId).commentValue().items.single().content)
            assertEquals("/api/store/search", server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl?.encodedPath)
            assertEquals("/web/book/bestbookmarks?bookId=490081&maxIdx=0&count=100", server.takeRequest(3, TimeUnit.SECONDS)?.path)
            assertEquals("/book-detail?type=1&v=ca232fc0577a61ca2b08758", server.takeRequest(3, TimeUnit.SECONDS)?.path)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun reviewPagingUsesLastIndexAndSyncKey() = runBlocking {
        MockWebServer().use { server ->
            val provider = provider(server)
            server.json(reviews)
            val page = provider.getBookReviews("b123").commentValue()
            assertEquals("20:8192", page.nextCursor)
            assertEquals(36, page.totalCount)
            assertEquals("长评", page.items.single().content)
            assertEquals("读者", page.items.single().author)
            request(server, "/review/list")
            server.json("""{"reviews":[],"reviewsHasMore":0,"reviewsCnt":36}""")
            assertFalse(provider.getBookReviews("b123", page.nextCursor).commentValue().hasMore)
            val next = request(server, "/review/list")
            assertEquals(20, next.getInt("maxIdx"))
            assertEquals(8192, next.getInt("synckey"))
        }
    }

    @Test fun authenticationRateLimitAndEmptyResponsesReturnDistinctErrors() = runBlocking {
        MockWebServer().use { server ->
            val provider = provider(server)
            server.enqueue(MockResponse().setResponseCode(401).setBody("invalid"))
            val unauthorized = provider.validateKey("wrk-invalid") as SourceResult.Error
            assertEquals(SourceException.LoginFailureKind.CREDENTIALS,
                (unauthorized.exception as SourceException.LoginError).kind)
            assertFalse(unauthorized.exception.message.orEmpty().contains("wrk-invalid"))
            request(server, "/_list", "wrk-invalid")

            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "5"))
            val limited = provider.searchBooks("书") as SourceResult.Error
            assertEquals(SourceException.LoginFailureKind.RATE_LIMITED, (limited.exception as SourceException.LoginError).kind)
            assertTrue(provider.searchBooks("另一本") is SourceResult.Error)
            assertEquals(2, server.requestCount)

            server.enqueue(MockResponse().setBody(""))
            val empty = provider(server).validateKey("wrk-example") as SourceResult.Error
            assertTrue(empty.exception.message.orEmpty().contains("空响应"))
        }
    }

    @Test fun partialSummaryKeepsHighlightsWhenReviewsFail() = runBlocking {
        MockWebServer().use { server ->
            val provider = provider(server)
            server.json("""{"items":[{"bookmarkId":"one","markText":"一段文字","totalCount":5}]}""")
            server.enqueue(MockResponse().setResponseCode(503))
            val result = provider.getChapterCommentSummary("b", "12").commentValue()
            assertEquals(5, result.paragraphSummaries.single().count)
            assertTrue(result.notice.orEmpty().contains("503"))
        }
    }

    @Test fun cancellationPassesThroughCancellableNetworkRead() = runBlocking {
        MockWebServer().use { server ->
            val provider = provider(server)
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val result = runCatching { withTimeout(1_000) { provider.searchBooks("一本书") } }
            assertTrue(result.exceptionOrNull() is CancellationException)
            assertEquals(1, server.requestCount)
        }
    }

    private fun provider(server: MockWebServer) = WeReadCommentProvider(
        { "wrk-example" }, OkHttpClient(), server.url("/api/agent/gateway"), minimumIntervalMs = 0, clock = { 10_000L },
    )

    private fun MockWebServer.json(body: String) =
        enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))

    private fun request(server: MockWebServer, api: String, token: String = "wrk-example"): JSONObject {
        val request = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/agent/gateway", request.path)
        assertEquals("Bearer $token", request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))
        val json = JSONObject(request.body.readUtf8())
        assertEquals(api, json.getString("api_name"))
        assertEquals("1.0.7", json.getString("skill_version"))
        return json
    }

    private val reviews = """{"reviewsCnt":36,"reviewsHasMore":1,"synckey":8192,"reviews":[
        {"idx":20,"review":{"reviewId":"review-id","review":{"content":"长评","author":{"name":"读者"}}}}]}"""
}

internal const val publicWeReadSearch = """{"results":[{"scope":0,"books":[{"bookInfo":{"bookId":"b123",
    "title":"长夜","author":"作者","deepLink":"https://weread.qq.com/book-detail?type=1&v=publicToken"}}]}]}"""

internal const val publicWeReadBookmarks = """{"bestBookMarks":{"chapters":[{"chapterUid":12,"chapterIdx":1,"title":"第一章 雨"}],
    "items":[{"bookmarkId":"mark","chapterUid":12,"markText":"深夜下起了雨","totalCount":52}]}}"""

internal const val publicWeReadDetail = """<script>window.__NUXT__=(function(a,b,c){return {data:[{
    bestBookMarks:{chapters:[{chapterUid:12,chapterIdx:1,title:"第一章 雨"}],
    items:[{bookmarkId:"mark",markText:a,totalCount:52}]},
    reviewData:{reviewsCnt:106215,reviews:[{review:{reviewId:"review-id",review:{content:b,author:{name:c}}}}]}
    }]}}("深夜下起了雨","长评","读者"));</script>"""
