package com.example.source.impl

import android.content.Context
import com.example.comments.commentValue
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AliceSwCommentTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val calls = mutableListOf<Request>()

    @Before fun pinMirror() {
        AliceSwEndpoints.clearFailedHostsForTests()
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit()
            .putString("domain", HOST).putLong("timestamp", System.currentTimeMillis()).commit()
    }

    @Test fun loadsBookAndChapterCommentsWithAvatarsAndPagination() = runBlocking {
        val source = source { request ->
            assertEquals("/api/v1/comments", request.url.encodedPath)
            when (request.url.queryParameter("target_type")) {
                "book" -> {
                    assertEquals("41", request.url.queryParameter("target_id"))
                    page("""{"comments":[$COMMENT],"total":170,"has_more":true}""")
                }
                "chapter" -> {
                    assertEquals("52", request.url.queryParameter("target_id"))
                    assertEquals("2", request.url.queryParameter("page"))
                    page("""{"comments":[$COMMENT],"has_more":false,"total_pages":6}""")
                }
                else -> error("Unexpected target")
            }
        }
        assertTrue(source.supportsNovelComments)
        val book = source.getBookReviews("41").commentValue()
        val row = book.items.single()
        assertEquals("123456", row.id)
        assertEquals("读者A", row.author)
        assertEquals("评论正文", row.content)
        assertEquals("https://$HOST/api/v1/media/avatars/abc.jpg", row.avatarUrl)
        assertEquals("2026-08-10 12:34", row.createdAtText)
        assertEquals(3, row.likes)
        assertEquals(2, row.replyCount)
        assertTrue(row.isAuthor && row.hasReplies && row.canLoadMoreReplies)
        assertEquals(170, book.totalCount)
        assertTrue(book.hasMore)
        assertEquals("2", book.nextCursor)
        val chapter = source.getChapterComments("41", "52", "2").commentValue()
        assertEquals(1, chapter.totalCount)
        assertFalse(chapter.hasMore)
        assertNull(chapter.nextCursor)
    }

    @Test fun loadsReplyAuthorAndUsesTotalPagesWhenHasMoreIsAbsent() = runBlocking {
        val source = source { request ->
            assertEquals("/api/v1/comments/123456/replies", request.url.encodedPath)
            page("""{"replies":[{"comment_no":654321,"user":{"nickname":"读者B"},"content":" 回复 ",
                "like_count":5,"created_at":"2026-08-11","reply_to":"读者A"}],"total_pages":3}""")
        }
        val page = source.getCommentReplies("41", "52", "123456", cursor = "2").commentValue()
        val reply = page.items.single()
        assertEquals(listOf("654321", "读者B", "读者A", "回复", "2026-08-11"),
            listOf(reply.id, reply.author, reply.replyToAuthor, reply.content, reply.createdAtText))
        assertEquals(5, reply.likes)
        assertEquals("3", page.nextCursor)
        assertTrue(source.getCommentReplies("41", "52", "../comments") is SourceResult.Error)
        assertEquals(1, calls.size)
    }

    @Test fun summaryCombinesCountsAndKeepsEitherSuccessfulSide() = runBlocking {
        var unavailable = emptySet<String>()
        val source = source { request ->
            if (request.url.encodedPath == "/books/41") return@source 200 to "<html></html>"
            val type = request.url.queryParameter("target_type")!!
            when {
                type in unavailable -> 404 to "{}"
                type == "chapter" -> page("""{"comments":[$COMMENT],"total":42}""")
                else -> page("""{"comments":[$COMMENT]}""")
            }
        }
        suspend fun counts() = source.getChapterCommentSummary("41", "52").commentValue().let {
            it.chapterCommentCount to it.bookReviewCount
        }
        assertEquals(42 to 1, counts())
        unavailable = setOf("chapter")
        assertEquals(0 to 1, counts())
        unavailable = setOf("book")
        assertEquals(42 to 0, counts())
        unavailable = setOf("chapter", "book")
        assertEquals(SourceException.BookNotFound,
            (source.getChapterCommentSummary("41", "52") as SourceResult.Error).exception)
    }

    @Test fun retriesMissingShareNumberWithResolvedInternalIdAndCachesIt() = runBlocking {
        val source = source { request ->
            when (request.url.encodedPath) {
                "/books/748852" -> 200 to """<script>window.book = {"bookId":50477};</script>"""
                "/api/v1/comments" -> when (request.url.queryParameter("target_id")) {
                    "748852" -> 404 to "{}"
                    "50477" -> page("""{"comments":[$COMMENT],"total":21}""")
                    else -> error("Unexpected target ID")
                }
                else -> error("Unexpected endpoint")
            }
        }
        assertEquals(21, source.getBookReviews("748852").commentValue().totalCount)
        assertEquals("123456", source.getBookReviews("748852", "2").commentValue().items.single().id)
        assertEquals(listOf("748852", null, "50477", "50477"), calls.map { it.url.queryParameter("target_id") })
        assertEquals(listOf("1", null, "1", "2"), calls.map { it.url.queryParameter("page") })
    }

    @Test fun invalidChapterSkipsChapterRequestAndEmptyBookHasNoCursor() = runBlocking {
        val source = source { request ->
            assertEquals("book", request.url.queryParameter("target_type"))
            page("""{"comments":[],"comments_closed":true,"has_more":true}""")
        }
        assertEquals(0, source.getChapterCommentSummary("41", "legacy-chapter").commentValue().chapterCommentCount)
        val page = source.getBookReviews("41", "2").commentValue()
        assertTrue(page.items.isEmpty())
        assertEquals(0, page.totalCount)
        assertNull(page.nextCursor)
        assertTrue(source.getChapterComments("41", "../52") is SourceResult.Error)
        assertTrue(source.getBookReviews("../41") is SourceResult.Error)
        assertEquals(2, calls.size)
    }

    @Test fun aCommentRefusalStopsAtTheSelectedMirror() = runBlocking {
        val source = source { 403 to "verification required" }
        assertTrue((source.getBookReviews("41") as SourceResult.Error).exception is SourceException.LoginError)
        assertEquals(1, calls.size)
    }

    private fun source(respond: (Request) -> Pair<Int, String>): AliceSwSource {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            calls += request
            assertEquals(HOST, request.url.host)
            assertEquals("GET", request.method)
            if (request.url.encodedPath.startsWith("/api/v1/comments")) {
                assertEquals("20", request.url.queryParameter("page_size"))
            }
            val (status, body) = respond(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                .message("fixture").body(body.toResponseBody()).build()
        }.build()
        val auth = object : AliceSwAuthStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) = Unit
            override fun remove(key: String) = Unit
        }
        return AliceSwSource(context, AliceSwEndpoints(context, client), client, auth)
    }

    private fun page(data: String) = 200 to """{"code":200,"data":$data}"""

    private companion object {
        const val HOST = "alicesw-comments.example"
        const val COMMENT = """{"comment_no":123456,"content":"评论正文","created_at":"2026-08-10T12:34:56Z",
            "like_count":3,"reply_count":2,"user":{"nickname":"读者A","is_author":true,
            "avatar_url":"/api/v1/media/avatars/abc.jpg"}}"""
    }
}
