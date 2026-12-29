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
            assertEquals(book, request.url.queryParameter("book_id"))
            assertEquals(chapter, request.url.queryParameter("item_id"))
            assertNull(request.header("Authorization"))
            if (request.method == "GET") {
                """{"data":{"chapter_comment_count":8,"data":{"0":{"count":3,"group_id":"7405908406688547354"},"1":{"count":1}}}}"""
            } else {
                val buffer = Buffer()
                request.body?.writeTo(buffer)
                val body = JSONObject(buffer.readUtf8())
                assertEquals("7405908406688547354", request.url.queryParameter("group_id"))
                assertEquals("cursor-in", body.getString("cursor"))
                assertEquals(0, body.getJSONObject("business_param").getInt("para_index"))
                """{"data":{"data_list":[{"comment":{"comment_id":"9007199254740993","common":{"content":{"text":"段评"},
                 "user_info":{"base_info":{"user_name":"读者"}}},"stat":{"digg_count":3}}}],
                 "common_list_info":{"cursor":"cursor-out","has_more":1,"total_count":3}}}"""
            }
        })
        val parts = gateway.parseHtmlBody("<article><header>第一章</header><p>这是第一段小说正文。</p><p> </p><p>这是第二段小说正文。</p></article>")
        val paragraphs = parts.filterIsInstance<NovelPart.Text>().map { it.value }
        val summary = gateway.commentSummary(book, "https://fanqienovel.com/reader/$chapter").commentValue()
        assertEquals(8, summary.chapterCommentCount)
        val first = CommentMatcher.anchorParagraphs(paragraphs, summary, true).getValue(0)
        assertEquals("这是第一段小说正文。", paragraphs[first.paragraphIndex])
        val page = gateway.paragraphComments(book, chapter, 0, first.summaries.single().anchorId, "cursor-in").commentValue()
        assertEquals("9007199254740993", page.items.single().id)
        assertEquals(3, page.items.single().likes)
        assertEquals("cursor-out", page.nextCursor)
        assertEquals(2, requests.size)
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
