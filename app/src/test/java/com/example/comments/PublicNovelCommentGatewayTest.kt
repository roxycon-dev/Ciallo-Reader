package com.example.comments

import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.impl.FanqieGateway
import com.example.source.impl.NovelPart
import com.example.source.impl.SfacgCommentGateway
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PublicNovelCommentGatewayTest {
    @Test fun fanqieConnectsSummaryAndDetailToCleanBodyIndices() = runBlocking {
        val book = "7405908406688547350"
        val chapter = "7405908406688547353"
        val requests = mutableListOf<Request>()
        val gateway = FanqieGateway(client { request ->
            requests += request
            assertEquals("GET", request.method)
            assertEquals(book, request.url.queryParameter("book_id"))
            assertEquals(chapter, request.url.queryParameter("item_id"))
            assertEquals("1967", request.url.queryParameter("aid"))
            assertNull(request.header("Authorization"))
            assertTrue(request.header("User-Agent").orEmpty().startsWith("com.dragon.read/"))
            when (request.url.encodedPath) {
                "/reading/ugc/idea/list/v/" ->
                    """{"code":0,"message":"SUCCESS","data":{"idea_data":{"-1":{"idea_count":5},"0":{"idea_count":3},"1":{"idea_count":1},"10000":{"idea_count":183}}}}"""
                "/reading/ugc/idea/comment_list/v/" -> {
                    when (request.url.queryParameter("para_index")) {
                        "0" -> {
                            assertEquals("20", request.url.queryParameter("offset"))
                            """{"code":0,"message":"SUCCESS","data":{"comments":[{"comment_id":"9007199254740993","text":"段评正文",
                             "user_info":{"user_name":"读者甲","user_avatar":"https://example.com/a.jpg","is_author":true},
                             "digg_count":3,"reply_count":2,"has_reply":true,"create_timestamp":1700000000}],
                             "count":45,"has_more":true,"next_offset":40,"para_src_content":"这是第一段小说正文。"}}"""
                        }
                        "10000" -> {
                            assertEquals("0", request.url.queryParameter("offset"))
                            """{"code":0,"message":"SUCCESS","data":{"comments":[{"comment_id":"9007199254740994","text":"章评正文",
                             "user_info":{"user_name":"读者乙"},"digg_count":9,"reply_count":0,"has_reply":false,"create_timestamp":1700000100}],
                             "count":183,"has_more":false,"next_offset":1}}"""
                        }
                        else -> error("unexpected para_index: ${request.url.queryParameter("para_index")}")
                    }
                }
                else -> error("unexpected path: ${request.url.encodedPath}")
            }
        })
        val parts = gateway.parseHtmlBody("<article><header>第一章</header><p>这是第一段小说正文。</p><p> </p><p>这是第二段小说正文。</p></article>")
        val paragraphs = parts.filterIsInstance<NovelPart.Text>().map { it.value }
        val summary = gateway.commentSummary(book, "https://fanqienovel.com/reader/$chapter").commentValue()
        assertEquals(183, summary.chapterCommentCount)
        assertNull(summary.notice)
        val first = CommentMatcher.anchorParagraphs(paragraphs, summary, true).getValue(0)
        assertEquals("这是第一段小说正文。", paragraphs[first.paragraphIndex])
        val page = gateway.paragraphComments(book, chapter, 0, first.summaries.single().anchorId, "20").commentValue()
        assertEquals("9007199254740993", page.items.single().id)
        assertEquals("段评正文", page.items.single().content)
        assertEquals("读者甲", page.items.single().author)
        assertTrue(page.items.single().isAuthor)
        assertTrue(page.items.single().hasReplies)
        assertEquals("这是第一段小说正文。", page.items.single().quoteText)
        assertNotNull(page.items.single().createdAtText)
        assertEquals(3, page.items.single().likes)
        assertEquals(2, page.items.single().replyCount)
        assertEquals("40", page.nextCursor)
        assertTrue(page.hasMore)
        val chapPage = gateway.chapterComments(book, chapter, null).commentValue()
        assertEquals("章评正文", chapPage.items.single().content)
        assertEquals(183, chapPage.totalCount)
        assertFalse(chapPage.hasMore)
        assertEquals(3, requests.size)
    }

    @Test fun fanqieBookReviewsUseBookOnlyAndServerOffset() = runBlocking {
        val book = "7380211153592388632"
        val chapter = "7380211177139208728"
        val gateway = FanqieGateway(client { request ->
            val url = request.url
            if (url.encodedPath.endsWith("/idea/list/v/")) return@client """{"data":{"idea_data":{}}}"""
            assertEquals("reading.snssdk.com", url.host)
            assertEquals("/reading/ugc/novel_comment/book/v/", url.encodedPath)
            assertEquals(book, url.queryParameter("book_id"))
            assertEquals("20", url.queryParameter("count"))
            assertNull(url.queryParameter("item_id"))
            assertNull(url.queryParameter("para_index"))
            assertNull(request.header("Authorization"))
            when (url.queryParameter("offset")) {
                "0" -> """{"code":0,"data":{"comment":[{"comment_id":"7410004521599910718","text":"精彩",
                    "user_info":{"user_name":"甲","user_avatar":"https://example.org/a.jpg","is_author":true},
                    "score":"8","digg_count":123,"reply_count":2,"is_hot":true,"create_timestamp":1725279974}],
                    "comment_cnt":27144,"score_cnt":119745,"has_more":true,"next_offset":20}}"""
                "20" -> """{"data":{"comment":null,"comment_cnt":27144,"has_more":false}}"""
                else -> error("unexpected offset")
            }
        })
        val page = gateway.bookReviews(book, null).commentValue()
        assertEquals(27144, page.totalCount)
        assertEquals("20", page.nextCursor)
        assertTrue(page.hasMore)
        val item = page.items.single()
        assertEquals("7410004521599910718", item.id)
        assertEquals("精彩", item.content)
        assertEquals("甲", item.author)
        assertEquals("https://example.org/a.jpg", item.avatarUrl)
        assertEquals(8, item.ratingOutOfTen)
        assertEquals(123, item.likes)
        assertEquals(2, item.replyCount)
        assertTrue(item.isAuthor && item.isHot && item.hasReplies)
        assertNotNull(item.createdAtText)
        val end = gateway.bookReviews(book, page.nextCursor).commentValue()
        assertTrue(end.items.isEmpty())
        assertFalse(end.hasMore)
        assertEquals(27144, gateway.commentSummary(book, chapter).commentValue().bookReviewCount)
        assertEquals(0, gateway.commentSummary("7143038691944959011", chapter).commentValue().bookReviewCount)
    }

    @Test fun fanqieTreatsNullCommentsArrayAsEmptyPage() = runBlocking {
        val book = "7380211153592388632"
        val chapter = "7380211177139208728"
        val gateway = FanqieGateway(client {
            """{"code":0,"message":"SUCCESS","data":{"comments":null,"count":0,"has_more":false,"next_offset":0,"para_src_content":""}}"""
        })
        assertTrue(gateway.bookReviews(book, null).commentValue().items.isEmpty())
        val chapPage = gateway.chapterComments(book, chapter, null).commentValue()
        assertTrue(chapPage.items.isEmpty())
        assertFalse(chapPage.hasMore)
        assertNull(chapPage.nextCursor)
        assertEquals(0, chapPage.totalCount)

        val paraPage = gateway.paragraphComments(book, chapter, 0, chapter, null).commentValue()
        assertTrue(paraPage.items.isEmpty())
        assertFalse(paraPage.hasMore)
        assertNull(paraPage.nextCursor)
        assertEquals(0, paraPage.totalCount)
    }

    @Test fun emptyFanqieBodyAndSf401AreExplicitFailures() = runBlocking {
        val fanqie = FanqieGateway(client { "" })
        val error = fanqie.commentSummary("7405908406688547350", "7405908406688547353") as SourceResult.Error
        assertTrue(error.exception.message.orEmpty().contains("空响应"))
        val sf = SfacgCommentGateway(client(401) { """{"status":{"httpCode":401},"data":null}""" })
        val denied = sf.summary("707553", "https://m.sfacg.com/c/8534412/") as SourceResult.Error
        assertEquals(SourceException.LoginFailureKind.CREDENTIALS, (denied.exception as SourceException.LoginError).kind)
    }

    @Test fun sfUsesChapterSnapshotForParagraphAndChapterPages() = runBlocking {
        var calls = 0
        val gateway = SfacgCommentGateway(client { request ->
            calls++
            assertEquals("/chaps/0/8534412/tsukkomis", request.url.encodedPath)
            """{"status":{"httpCode":200},"data":[
                {"tsukkomiId":1,"content":"段评","paragraphIndex":2,"paragraphId":"paragraph","user":{"nickName":"读者"}},
                {"commentId":2,"content":"章评"}]}"""
        })
        val chapter = "https://m.sfacg.com/c/8534412/"
        val result = gateway.summary("707553", chapter).commentValue()
        assertEquals(1, result.chapterCommentCount)
        assertEquals(ParagraphCommentSummary(2, null, 1, "paragraph"), result.paragraphSummaries.single())
        assertEquals("段评", gateway.paragraph(chapter, 2, "paragraph", null).commentValue().items.single().content)
        assertEquals("章评", gateway.chapterComments(chapter, null).commentValue().items.single().content)
        assertEquals(1, calls)
    }

    private fun client(status: Int = 200, body: (Request) -> String): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
                .body(body(request).toResponseBody("application/json".toMediaType())).build()
        }.build()
}
