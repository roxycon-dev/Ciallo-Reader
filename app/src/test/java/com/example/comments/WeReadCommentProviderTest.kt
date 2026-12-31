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
            assertEquals(listOf("mark"), summary.paragraphSummaries.map { it.anchorId })
            assertEquals(PillKind.COMMENT, summary.paragraphSummaries.single().pillKind)
            assertEquals(1, summary.paragraphSummaries.single().count)
            assertEquals(52, summary.paragraphSummaries.single().quotes.single().count)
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
            assertEquals(listOf("thought"), repository.loadParagraphComments(bundle, 0).commentValue().items.map { it.id })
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
            assertEquals("3", requests[2].requestUrl?.queryParameter("listMode"))
            assertNull(requests[2].requestUrl?.queryParameter("count"))
            assertNull(requests[2].requestUrl?.queryParameter("maxIdx"))
            assertEquals("/web/review/single?reviewId=thought&commentsCount=20&synckey=0", requests[4].path)
            assertEquals("/web/review/list/best?bookId=b123&count=20&maxIdx=20&synckey=9", requests.last().path)
            assertTrue(requests.all { it.getHeader("Cookie") == cookies })
            assertTrue(requests.all { it.getHeader("Referer") == server.url("/web/reader/b123").toString() })
            assertEquals(server.url("/").toString().trimEnd('/'), requests[0].getHeader("Origin"))
        }
    }

    @Test fun loggedChaptersFallbackToPublicOnExpired() = runBlocking {
        MockWebServer().use { server ->
            val provider = webProvider(server, session = "wr_vid=7; wr_skey=expired")
            server.json("""{"errcode":-2012}""")
            server.json(publicWeReadChapters)
            server.json(publicWeReadBookmarks)
            server.enqueue(MockResponse().setBody(publicWeReadDetail))
            val bookId = "b123|publicToken"
            assertEquals(listOf("public", "12"), provider.getChapters(bookId).commentValue().map { it.chapterId })
            assertTrue(provider.sessionExpired.value)
            assertFalse(provider.isWebLoggedIn())
            val summary = provider.getChapterCommentSummary(bookId, "12").commentValue()
            assertNull(summary.notice)
            assertTrue(summary.sessionStale)
            assertEquals(PillKind.HIGHLIGHT, summary.paragraphSummaries.single().pillKind)
            assertEquals("mark", summary.highlights.single().id)
            assertTrue(summary.quotedComments.isEmpty())
            assertEquals("长评", provider.getBookReviews(bookId).commentValue().items.single().content)
            val requests = List(4) { requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)) }
            assertEquals(listOf("/web/book/chapterInfos", "/web/book/publicchapterInfos", "/web/book/bestbookmarks", "/book-detail"),
                requests.map { it.requestUrl?.encodedPath })
            assertNotNull(requests.first().getHeader("Cookie"))
            assertTrue(requests.drop(1).all { it.getHeader("Cookie") == null })
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun thoughtsUseModeThreeThenModeZeroForAnEmptyFirstPage() = runBlocking {
        MockWebServer().use { server ->
            val provider = webProvider(server)
            server.json(publicWeReadBookmarks)
            server.json("""{"reviews":[]}""")
            server.json("""{"reviews":[
                {"reviewId":"right","chapterUid":12,"markText":"深夜下起了雨","content":"这句写得真好"},
                {"reviewId":"wrong","chapterUid":3,"abstract":"别章","content":"别章想法"},
                {"reviewId":"unquoted","chapterUid":12,"content":"没有引用"}]}""")
            server.json("""{"reviews":[]}""")
            val summary = provider.getChapterCommentSummary("b123", "12").commentValue()
            assertEquals(listOf("right", "unquoted"), summary.quotedComments.map { it.id })
            assertEquals("深夜下起了雨", summary.quotedComments.first().quoteText)
            assertFalse(summary.sessionStale)
            val requests = List(4) { requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)) }
            val thoughts = requests.slice(1..2).map { requireNotNull(it.requestUrl) }
            assertEquals(listOf("3", "0"), thoughts.map { it.queryParameter("listMode") })
            assertTrue(thoughts.all { it.queryParameter("listType") == "8" && it.queryParameter("mine") == null })
            assertTrue(thoughts.all { it.queryParameter("chapterUid") == "12" && it.queryParameter("maxIdx") == null && it.queryParameter("count") == null })
            assertNull(requests.last().requestUrl?.queryParameter("listType"))
        }
    }

    @Test fun guestChaptersPostTheRawBookIdAndCacheTheFullTocOnDisk() = runBlocking {
        MockWebServer().use { server ->
            val file = directory.root.resolve("public-toc.json")
            var now = 10_000L
            fun provider() = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"), server.url("/"), 0,
                dataCache = CommentCacheStore(file, now = { now }), clock = { now })
            val chapters = """{"data":[{"updated":[{"chapterUid":1,"chapterIdx":0,"title":"序"},
                {"chapterUid":7,"chapterIdx":1,"title":"病隙碎笔"},{"chapterUid":99,"chapterIdx":2,"title":"第三章 梦"}]}]}"""
            server.json(chapters)
            val first = provider().getChapters("b123|token").commentValue()
            assertEquals(listOf("public", "1", "7", "99"), first.map { it.chapterId })
            val real = first.drop(1)
            assertEquals("1", CommentMatcher.alignChapter(10, "序", real, allowPositionFallback = false)?.chapterId)
            assertEquals("7", CommentMatcher.alignChapter(10, "第二章 病隙碎笔", real, allowPositionFallback = false)?.chapterId)
            assertEquals("99", CommentMatcher.alignChapter(10, "第三章　梦", real, allowPositionFallback = false)?.chapterId)
            assertNull(CommentMatcher.alignChapter(1, "异版新增章节", real, allowPositionFallback = false))
            now += 6 * 24 * 60 * 60_000L
            assertEquals(first, provider().getChapters("b123").commentValue())
            assertEquals(1, server.requestCount)
            val request = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("POST", request.method)
            assertEquals("/web/book/publicchapterInfos", request.path)
            assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))
            assertEquals("b123", JSONObject(request.body.readUtf8()).getJSONArray("bookIds").getString(0))
            assertNull(request.getHeader("Cookie"))
            now += 24 * 60 * 60_000L
            server.json("""{"data":[{"updated":[]}]}""")
            assertEquals(listOf("public"), provider().getChapters("b123").commentValue().map { it.chapterId })
        }
    }

    @Test fun sessionGuardPrefersCamelCaseAndDistinguishesAnEmptyObjectFromAnEmptyList() = runBlocking {
        MockWebServer().use { server ->
            for (gate in listOf("""{"errCode":-2010,"errcode":0}""", """{"errcode":-2012}""")) {
                val provider = webProvider(server)
                server.json(gate)
                val error = provider.getParagraphComments("b123", "12", 0) as SourceResult.Error
                assertEquals(SourceException.LoginFailureKind.CREDENTIALS, (error.exception as SourceException.LoginError).kind)
                assertTrue(provider.sessionExpired.value)
                assertFalse(provider.isWebLoggedIn())
                val count = server.requestCount
                assertTrue(provider.getParagraphComments("b123", "12", 0).commentValue().items.isEmpty())
                assertEquals(count, server.requestCount)
            }
            val provider = webProvider(server)
            server.json("""{"errCode":0,"errcode":-2010,"reviews":[]}""")
            server.json("""{"reviews":[]}""")
            assertTrue(provider.getParagraphComments("b123", "12", 0).commentValue().items.isEmpty())
            assertTrue(provider.isWebLoggedIn())
            assertFalse(provider.sessionExpired.value)
            server.json("{}")
            assertTrue(provider.getParagraphComments("b123", "13", 0) is SourceResult.Error)
            assertTrue(provider.isWebLoggedIn())
            server.json("{}")
            server.enqueue(MockResponse().setBody(publicWeReadDetail))
            assertEquals("长评", provider.getBookReviews("b123|token").commentValue().items.single().content)
            assertFalse(provider.sessionExpired.value)
            assertEquals(7, server.requestCount)
        }
    }

    @Test fun guestNeverCallsAuthenticatedReviewEndpoints() = runBlocking {
        MockWebServer().use { server ->
            val provider = webProvider(server, session = null)
            assertTrue(provider.getParagraphComments("b123", "12", 0).commentValue().items.isEmpty())
            assertTrue(provider.getCommentReplies("b123", "12", "review", null, null).commentValue().items.isEmpty())
            server.enqueue(MockResponse().setBody(publicWeReadDetail))
            assertEquals("长评", provider.getBookReviews("b123|token").commentValue().items.single().content)
            assertEquals("/book-detail", server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl?.encodedPath)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun paragraphCommentsDeriveTheUidAndParseBothWrapperShapesAcrossPages() = runBlocking {
        MockWebServer().use { server ->
            val provider = webProvider(server)
            server.json("""{"synckey":47,"hasMore":true,"reviews":[
                {"idx":20,"likesCount":18,"commentsCount":4,"comments":[
                    {"comment":{"commentId":"r1","content":"同感","author":{"name":"甲"}}},
                    {"commentId":"r2","content":"也是","replyAuthor":{"name":"甲"}},
                    {"commentId":"r3","content":"略"}],
                  "review":{"reviewId":"nested","likesCount":1,"review":{"content":"  长夜  ","abstract":"夜色",
                  "markText":"另一个引用","range":"100-120","chapterUid":12,"createTime":1735732800,
                  "author":{"name":"乙","avatar":"avatar-url"}}}},
                {"reviewId":"empty","content":"   " ,"idx":20}]}""")
            server.json("""{"maxIdx":44,"reviewsHasMore":1,"synckey":48,"reviews":[
                {"review":{"reviewId":"wrapper","content":"同意","markText":"雨声","range":"101-115","chapterUid":12,
                "likesCount":4,"commentsCount":1}}]}""")
            server.json("""{"reviews":[{"reviewId":"flat","content":"末页","chapterUid":12}]}""")
            val page = provider.getParagraphComments("b123|token", "public", 0, "b123_12_100-120").commentValue()
            assertEquals(listOf("nested", "wrapper", "flat"), page.items.map { it.id })
            val (nested, wrapper, _) = page.items
            assertEquals("长夜", nested.content)
            assertEquals("夜色", nested.quoteText)
            assertEquals("100-120", nested.quoteRange)
            assertEquals(12, nested.chapterUid)
            assertEquals("乙", nested.author)
            assertEquals("avatar-url", nested.avatarUrl)
            assertEquals(18, nested.likes)
            assertEquals(4, nested.replyCount)
            assertNotNull(nested.createdAtText)
            assertEquals(listOf("r1", "r2"), nested.replies.map { it.id })
            assertEquals("甲", nested.replies.last().replyToAuthor)
            assertTrue(nested.canLoadMoreReplies)
            assertEquals("雨声", wrapper.quoteText)
            assertEquals("101-115", wrapper.quoteRange)
            assertEquals(4, wrapper.likes)
            assertEquals(1, wrapper.replyCount)
            assertFalse(page.hasMore)
            assertEquals(page, provider.getParagraphComments("b123", "12", 0).commentValue())
            val queries = List(3) { requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl) }
            assertEquals(listOf(null, "20", "44"), queries.map { it.queryParameter("maxIdx") })
            assertEquals(listOf("0", "47", "48"), queries.map { it.queryParameter("synckey") })
            assertTrue(queries.all { it.queryParameter("chapterUid") == "12" && it.queryParameter("listType") == "8" })
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun thoughtsContinueAfterTwoHundredRowsAndExpireAfterTenMinutes() = runBlocking {
        MockWebServer().use { server ->
            var clock = 1L
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/"), server.url("/"), 0,
                readCookies = { "wr_vid=7; wr_skey=session" }, clock = { clock })
            repeat(10) { page ->
                val rows = JSONArray((0 until 20).map { JSONObject().put("reviewId", "$page-$it").put("content", "想法") })
                server.json(JSONObject().put("reviews", rows).put("hasMore", true).put("maxIdx", (page + 1) * 20).toString())
            }
            val first = provider.getParagraphComments("book", "12", 0).commentValue()
            assertEquals(200, first.items.size)
            assertTrue(first.hasMore)
            assertEquals("200:0:3", first.nextCursor)
            clock += 10 * 60_000L - 1
            assertEquals(200, provider.getParagraphComments("book", "12", 1).commentValue().items.size)
            assertEquals(10, server.requestCount)
            server.json("""{"reviews":[{"reviewId":"later","content":"后续想法","chapterUid":12}]}""")
            val later = provider.getParagraphComments("book", "12", 0, cursor = first.nextCursor).commentValue()
            assertEquals("later", later.items.single().id)
            assertFalse(later.hasMore)
            clock++
            server.json("""{"reviews":[{"reviewId":"new","content":"新想法"}]}""")
            assertEquals("new", provider.getParagraphComments("book", "12", 1).commentValue().items.single().id)
            assertEquals(12, server.requestCount)
        }
    }

    @Test fun publicChapterThoughtsUseAtMostTwoBookmarkChaptersAndMergeWithoutDoubleCounting() = runBlocking {
        MockWebServer().use { server ->
            val provider = webProvider(server)
            server.json("""{"bestBookMarks":{"items":[
                {"bookmarkId":"b_12_100-116","markText":"深夜下起了雨窗边亮起了灯","totalCount":52,
                "users":[{"avatar":"a"},{"avatar":"b"},{"avatar":"c"}]},
                {"bookmarkId":"b_12_200-216","markText":"深夜下起了雨窗边亮起了灯","totalCount":30},
                {"bookmarkId":"b_13_10-20","markText":"屋外已经看不见月亮","totalCount":15},
                {"bookmarkId":"b_14_10-20","markText":"河边响起了回荡的歌","totalCount":5}]}}""")
            server.json("""{"reviews":[
                {"reviewId":"nearest","content":"准确","abstract":"深夜下起了雨窗边亮起了灯","range":"206-214","author":{"avatar":"a"}},
                {"reviewId":"first","content":"一起读","abstract":"窗边亮起了灯","range":"100-108","author":{"avatar":"b"}},
                {"reviewId":"same-avatar","content":"同感","abstract":"窗边亮起了灯","range":"103-112","author":{"avatar":"b"}},
                {"reviewId":"new-avatar","content":"好句","abstract":"窗边亮起了灯","range":"105-113","author":{"avatar":"d"}},
                {"reviewId":"orphan","content":"别有用心","abstract":"海风徐徐吹过沙滩","range":"501-510"}]}""")
            server.json("""{"reviews":[]}""")
            server.json("""{"reviews":[]}""")
            server.json("""{"reviews":[]}""")
            val summary = provider.getChapterCommentSummary("b", "public").commentValue()
            assertFalse(summary.sessionStale)
            val anchors = summary.paragraphSummaries.associateBy { it.anchorId }
            val first = anchors.getValue("b_12_100-116")
            assertEquals(3, first.count)
            assertEquals(PillKind.COMMENT, first.pillKind)
            assertEquals(52, first.quotes.single().count)
            assertEquals(listOf("b", "d", "a"), first.quotes.single().avatars)
            assertEquals(1, anchors.getValue("b_12_200-216").count)
            assertEquals(15, anchors.getValue("b_13_10-20").count)
            assertEquals(PillKind.HIGHLIGHT, anchors.getValue("b_13_10-20").pillKind)
            assertEquals(PillKind.HIGHLIGHT, anchors.getValue("b_14_10-20").pillKind)
            val orphan = anchors.getValue("orphan")
            assertEquals(12, orphan.chapterUid)
            assertEquals("501-510", orphan.quoteRange)
            assertEquals(PillKind.COMMENT, orphan.pillKind)
            assertEquals("b_12_200-216", summary.quotedComments.first().paragraphAnchorId)
            val queries = List(5) { requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl) }
            assertEquals(listOf("12", "13", "13"), queries.filter { it.encodedPath == "/web/review/list" }
                .map { it.queryParameter("chapterUid") })
        }
    }

    @Test fun publicSearchAndSnapshotProvideHighlightsAndSelectedReviewsWithoutKey() = runBlocking {
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/api/agent/gateway"),
                webHost = server.url("/"), minimumIntervalMs = 0, clock = { 10_000L })
            server.json(publicWeReadSearch)
            server.json("""{"data":[{"updated":[{"chapterUid":1,"chapterIdx":1,"title":"八百年后"},
                {"chapterUid":12,"chapterIdx":2,"title":"绯红"},{"chapterUid":17,"chapterIdx":3,"title":"孟川和云青萍"}]}]}""")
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
            val toc = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/web/book/publicchapterInfos", toc.path)
            val bookmarks = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            val detail = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/api/store/search", search.requestUrl?.encodedPath)
            assertEquals("长夜", search.requestUrl?.queryParameter("keyword"))
            assertEquals("/book-detail?type=1&v=publicToken", detail.path)
            assertEquals("/web/book/bestbookmarks?bookId=b123&maxIdx=0&count=1000", bookmarks.path)
            for (request in listOf(search, bookmarks, detail)) {
                assertEquals("GET", request.method)
                assertNull(request.getHeader("Authorization"))
                assertNull(request.getHeader("Cookie"))
            }
            assertEquals(4, server.requestCount)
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
            server.json("""{"data":[{"updated":[]}]}""")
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
            assertEquals("/web/book/publicchapterInfos", server.takeRequest(3, TimeUnit.SECONDS)?.path)
            assertEquals("/web/book/bestbookmarks", server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl?.encodedPath)
            val request = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/book-detail?type=1&v=publicToken", request.path)
            assertNull(request.getHeader("Authorization"))
            assertEquals(3, server.requestCount)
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
            server.json(publicWeReadChapters)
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
            assertEquals(2, server.requestCount)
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
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(publicWeReadDetail))

            val books = provider.searchBooks("蛊真人").commentValue()
            assertEquals(listOf("23607299|catalogued", "490081|ca232fc0577a61ca2b08758"), books.map { it.bookId })
            val match = requireNotNull(CommentMatcher.chooseBook("蛊真人", "蛊真人", books))
            assertEquals("蛊真人", match.title)
            assertEquals("长评", provider.getBookReviews(match.bookId).commentValue().items.single().content)
            assertEquals("/api/store/search", server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl?.encodedPath)
            assertEquals("/book-detail?type=1&v=ca232fc0577a61ca2b08758", server.takeRequest(3, TimeUnit.SECONDS)?.path)
            assertEquals(2, server.requestCount)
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

    @Test fun bookReviewsOmitListTypeAndParseIdxPaginationAndStarRating() = runBlocking {
        MockWebServer().use { server ->
            val provider = webProvider(server)
            server.json("""{"synckey":99,"reviewsHasMore":1,"reviewsCnt":5557,"reviews":[
                {"idx":1,"review":{"reviewId":"r1","likesCount":1050,"commentsCount":29,
                    "review":{"reviewId":"r1","content":"好书","star":100,"author":{"name":"读者1"}}}},
                {"idx":20,"review":{"reviewId":"r2","likesCount":12,"commentsCount":0,
                    "review":{"reviewId":"r2","content":"不错","star":80,"author":{"name":"读者2"}}}}]}""")
            server.json("""{"synckey":100,"reviewsHasMore":0,"reviewsCnt":5557,"reviews":[
                {"idx":60,"review":{"reviewId":"r3","likesCount":5,"review":{"reviewId":"r3","content":"末页","star":60}}}]}""")

            val page1 = provider.getBookReviews("b123").commentValue()
            assertEquals(5557, page1.totalCount)
            assertTrue(page1.hasMore)
            assertEquals("20:99", page1.nextCursor)
            assertEquals(listOf(10, 8), page1.items.map { it.ratingOutOfTen })
            assertEquals(listOf(1050, 12), page1.items.map { it.likes })
            assertEquals(29, page1.items.first().replyCount)

            val page2 = provider.getBookReviews("b123", page1.nextCursor).commentValue()
            assertFalse(page2.hasMore)
            assertEquals(listOf("r3"), page2.items.map { it.id })
            assertEquals(6, page2.items.single().ratingOutOfTen)

            val r1 = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl)
            val r2 = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl)
            assertEquals("/web/review/list/best", r1.encodedPath)
            assertNull(r1.queryParameter("listType"))
            assertEquals("0", r1.queryParameter("maxIdx"))
            assertEquals("20", r2.queryParameter("maxIdx"))
            assertEquals("99", r2.queryParameter("synckey"))
        }
    }

    @Test fun initialThoughtsOmitCountAndParseChapterTotalAndCommentsForList() = runBlocking {
        MockWebServer().use { server ->
            val provider = webProvider(server)
            server.json("""{"chapterTotalCount":14234,"hasMore":0,"synckey":123,"reviews":[
                {"reviewId":"t1","commentsCount":2,"commentsForList":[
                    {"commentId":"c1","content":"回复1","author":{"name":"甲"},"createTime":1735732800},
                    {"commentId":"c2","content":"回复2","author":{"name":"乙"},"createTime":1735732900}
                ],"review":{"reviewId":"t1","chapterUid":506,"abstract":"其实每时每刻我们都是幸运的","range":"868-903","content":"珍惜"}}]}""")
            val page = provider.getParagraphComments("22737189", "506", 0).commentValue()
            assertEquals(14234, page.totalCount)
            assertFalse(page.hasMore)
            val thought = page.items.single()
            assertEquals(listOf("c1", "c2"), thought.replies.map { it.id })
            assertEquals(2, thought.replyCount)
            val req = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl)
            assertEquals("/web/review/list", req.encodedPath)
            assertNull(req.queryParameter("count"))
            assertNull(req.queryParameter("maxIdx"))
            assertEquals("506", req.queryParameter("chapterUid"))
        }
    }

    @Test fun commentRepliesPaginateViaCommentLoadMoreWithCommentsMaxIdx() = runBlocking {
        MockWebServer().use { server ->
            val provider = webProvider(server)
            val firstComments = JSONArray((0 until 20).map { i ->
                JSONObject().put("commentId", "c$i").put("content", "回复$i").put("author", JSONObject().put("name", "用户$i"))
            })
            server.json(JSONObject().put("commentsCount", 29).put("comments", firstComments).toString())
            server.json("""{"commentsCount":29,"commentsHasMore":false,"comments":[
                {"commentId":"c20","content":"第21条","author":{"name":"用户20"}}]}""")

            val p1 = provider.getCommentReplies("22737189", "506", "r1", null, null).commentValue()
            assertEquals(20, p1.items.size)
            assertEquals("20", p1.nextCursor)
            val p2 = provider.getCommentReplies("22737189", "506", "r1", null, p1.nextCursor).commentValue()
            assertEquals(listOf("c20"), p2.items.map { it.id })
            assertNull(p2.nextCursor)

            val u1 = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl)
            val u2 = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl)
            assertEquals("/web/review/single", u1.encodedPath)
            assertEquals("/web/review/commentloadmore", u2.encodedPath)
            assertEquals("20", u2.queryParameter("commentsMaxIdx"))
            assertEquals("20", u2.queryParameter("commentsCount"))
        }
    }

    @Test fun autoRenewalRetriesOnStaleCodeAndEmptyResponseAndPersistsUpdatedCookies() = runBlocking {
        MockWebServer().use { server ->
            var savedCookie: String? = null
            val cookies = "wr_vid=7; wr_skey=old; wr_rt=refresh123; wr_ql=0"
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"), server.url("/"), 0,
                readCookies = { savedCookie ?: cookies }, saveCookies = { savedCookie = it }, clock = { 10_000L })

            // Case 1: -2012 triggers renewal then retries successfully
            server.json("""{"errcode":-2012}""")
            server.enqueue(MockResponse()
                .setHeader("Content-Type", "application/json")
                .addHeader("Set-Cookie", "wr_skey=newSkey; Path=/")
                .addHeader("Set-Cookie", "wr_rt=newRt; Path=/")
                .setBody("""{"succ":1}"""))
            server.json("""{"reviews":[{"reviewId":"ok1","content":"续期成功","chapterUid":506}]}""")
            val page1 = provider.getParagraphComments("b1", "506", 0).commentValue()
            assertEquals(listOf("ok1"), page1.items.map { it.id })
            assertFalse(provider.sessionExpired.value)
            assertTrue(savedCookie.orEmpty().contains("wr_skey=newSkey"))
            assertTrue(savedCookie.orEmpty().contains("wr_rt=newRt"))

            // Case 2: empty {} on review list also triggers renewal
            server.json("{}")
            server.enqueue(MockResponse()
                .setHeader("Content-Type", "application/json")
                .addHeader("Set-Cookie", "wr_skey=newerSkey; Path=/")
                .setBody("""{"succ":1}"""))
            server.json("""{"reviews":[{"reviewId":"ok2","content":"空响应续期","chapterUid":507}]}""")
            val page2 = provider.getParagraphComments("b1", "507", 0).commentValue()
            assertEquals(listOf("ok2"), page2.items.map { it.id })
            assertTrue(savedCookie.orEmpty().contains("wr_skey=newerSkey"))

            // Case 3: renewal returns -2012 -> marks sessionExpired
            server.json("""{"errcode":-2012}""")
            server.json("""{"errcode":-2012}""")
            val err = provider.getParagraphComments("b1", "508", 0)
            assertTrue(err is SourceResult.Error)
            assertTrue(provider.sessionExpired.value)

            val paths = List(8) { server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl?.encodedPath }
            assertEquals(listOf(
                "/web/review/list", "/web/login/renewal", "/web/review/list",
                "/web/review/list", "/web/login/renewal", "/web/review/list",
                "/web/review/list", "/web/login/renewal",
            ), paths)
        }
    }

    @Test fun mergeThoughtsGroupsDuplicateOrphanQuotesIntoSingleSummary() = runBlocking {
        MockWebServer().use { server ->
            val provider = webProvider(server)
            server.json("""{"bestBookMarks":{"items":[{"bookmarkId":"b1_506_1-5","chapterUid":506,"markText":"无关的一段文字","totalCount":5}]}}""")
            server.json("""{"reviews":[
                {"reviewId":"o1","chapterUid":506,"range":"712-725","abstract":"生病的经验是一步步懂得满足","content":"想法1","author":{"avatar":"a1"}},
                {"reviewId":"o2","chapterUid":506,"range":"712-725","abstract":"生病的经验是一步步懂得满足","content":"想法2","author":{"avatar":"a2"}},
                {"reviewId":"o3","chapterUid":506,"range":"712-726","abstract":"生病的经验是一步步懂得满足。","content":"想法3","author":{"avatar":"a3"}}
            ]}""")
            server.json("""{"reviews":[],"reviewsCnt":0}""")
            val summary = provider.getChapterCommentSummary("b1", "506").commentValue()
            assertEquals(2, summary.paragraphSummaries.size)
            val orphan = summary.paragraphSummaries.single { it.pillKind == PillKind.COMMENT }
            assertEquals(3, orphan.count)
            assertEquals(PillKind.COMMENT, orphan.pillKind)
            assertEquals(listOf("a1", "a2", "a3"), orphan.quotes.single().avatars)
            assertTrue(summary.quotedComments.all { it.paragraphAnchorId == orphan.anchorId })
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

    @Test fun fetchesUpTo1000BookmarksAndIncludesDescendantSubChapterHighlights() = runBlocking {
        MockWebServer().use { server ->
            val provider = WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"),
                server.url("/"), 0) { 10_000L }
            val chaptersJson = """{"data":[{"updated":[
                {"chapterUid":63,"chapterIdx":1,"level":1,"title":"东山宴"},
                {"chapterUid":64,"chapterIdx":2,"level":2,"title":"一"},
                {"chapterUid":65,"chapterIdx":3,"level":2,"title":"二"},
                {"chapterUid":72,"chapterIdx":10,"level":1,"title":"无相"}
            ]}]}"""
            val items = JSONArray().apply {
                put(JSONObject().put("bookmarkId", "b_64_1-20").put("chapterUid", 64).put("markText", "子章节一热门划线原文够长").put("totalCount", 300))
                put(JSONObject().put("bookmarkId", "b_65_1-20").put("chapterUid", 65).put("markText", "子章节二热门划线原文够长").put("totalCount", 250))
                for (i in 1..110) {
                    put(JSONObject().put("bookmarkId", "b_72_${i * 10}-${i * 10 + 9}").put("chapterUid", 72)
                        .put("markText", "远方章节划线文本第${i}条足够长").put("totalCount", 200 - i))
                }
            }
            val bookmarksJson = JSONObject().put("bestBookMarks", JSONObject()
                .put("chapters", JSONArray()
                    .put(JSONObject().put("chapterUid", 63).put("chapterIdx", 1).put("title", "东山宴"))
                    .put(JSONObject().put("chapterUid", 64).put("chapterIdx", 2).put("title", "一"))
                    .put(JSONObject().put("chapterUid", 65).put("chapterIdx", 3).put("title", "二"))
                    .put(JSONObject().put("chapterUid", 72).put("chapterIdx", 10).put("title", "无相")))
                .put("items", items)).toString()
            server.json(chaptersJson)
            server.json(bookmarksJson)
            val chapters = provider.getChapters("913320").commentValue()
            assertTrue(chapters.any { it.chapterId == "63" })
            val summary = provider.getChapterCommentSummary("913320", "63").commentValue()
            val bmReq = server.takeRequest(3, TimeUnit.SECONDS) // chapters
            assertEquals("/web/book/publicchapterInfos", bmReq?.requestUrl?.encodedPath)
            val marksReq = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("1000", marksReq.requestUrl?.queryParameter("count"))
            assertEquals(112, summary.highlights.size)
            val child1Para = summary.paragraphSummaries.single { it.anchorId == "b_64_1-20" }
            val child2Para = summary.paragraphSummaries.single { it.anchorId == "b_65_1-20" }
            val farPara = summary.paragraphSummaries.single { it.anchorId == "b_72_10-19" }
            assertFalse(child1Para.exactQuoteOnly)
            assertFalse(child2Para.exactQuoteOnly)
            assertTrue(farPara.exactQuoteOnly)
            assertEquals("东山宴 · 一", summary.highlights.single { it.id == "b_64_1-20" }.chapterTitle)
            assertEquals("无相", summary.highlights.single { it.id == "b_72_10-19" }.chapterTitle)
        }
    }

    private fun webProvider(server: MockWebServer, session: String? = "wr_vid=7; wr_skey=session") =
        WeReadCommentProvider({ null }, OkHttpClient(), server.url("/gateway"), server.url("/"), 0,
            readCookies = { session }, clock = { 10_000L })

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

internal const val publicWeReadChapters =
    """{"data":[{"updated":[{"chapterUid":12,"chapterIdx":1,"title":"第一章 雨"}]}]}"""

internal const val publicWeReadBookmarks = """{"bestBookMarks":{"chapters":[{"chapterUid":12,"chapterIdx":1,"title":"第一章 雨"}],
    "items":[{"bookmarkId":"mark","chapterUid":12,"markText":"深夜下起了雨","totalCount":52}]}}"""

internal const val publicWeReadDetail = """<script>window.__NUXT__=(function(a,b,c){return {data:[{
    bestBookMarks:{chapters:[{chapterUid:12,chapterIdx:1,title:"第一章 雨"}],
    items:[{bookmarkId:"mark",markText:a,totalCount:52}]},
    reviewData:{reviewsCnt:106215,reviews:[{review:{reviewId:"review-id",review:{content:b,author:{name:c}}}}]}
    }]}}("深夜下起了雨","长评","读者"));</script>"""
