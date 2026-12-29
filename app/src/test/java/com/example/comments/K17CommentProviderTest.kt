package com.example.comments

import com.example.source.SourceResult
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
class K17CommentProviderTest {
    @Test fun searchesWorksAndPaginatesThreadsAndReplies() = runBlocking {
        MockWebServer().use { server ->
            val provider = K17CommentProvider(OkHttpClient(), server.url("/"), 0)
            server.enqueue(MockResponse().setBody("""{"status":{"code":0},"data":{"lists":[{"id":42,"bookName":"测试书",
                "authorPenName":"作者","coverImg":"https://example.org/cover","introduction":"<b>简介</b>"}]}}"""))
            val book = provider.searchBooks("测试书").commentValue().single()
            assertEquals(listOf("42", "测试书", "作者", "简介", "https://example.org/cover"),
                listOf(book.bookId, book.title, book.author, book.intro, book.coverUrl))
            assertEquals("42", provider.getChapters("42").commentValue().single().chapterId)
            val thread = """{"id":97,"groupId":28,"title":"话题","summary":"摘要","replyCount":3,"praiseCount":8,
                "createTime":"2026-12-29","userInfo":{"nickName":"读者","headImg":"https://example.org/a"}}"""
            server.enqueue(MockResponse().setBody("""{"status":{"code":0},"data":[$thread],"curPage":1,"totalPage":2,"totalNum":23}"""))
            server.enqueue(MockResponse().setBody("""{"status":{"code":0},"data":[$thread],"hasMore":1,"totalNum":23}"""))
            server.enqueue(MockResponse().setBody("""{"status":{"code":0},"data":[$thread],"curPage":2,"totalPage":2}"""))
            server.enqueue(MockResponse().setBody("""{"status":{"code":0},"data":[{"id":110,"content":"回复","createTime":123,
                "likeCount":4,"userInfo":{"nickName":"访客"}}],"curPage":2,"totalPage":3}"""))
            server.enqueue(MockResponse().setBody("""{"status":{"code":0},"hasMore":0,"curPage":3,"totalNum":0,"totalPage":0}"""))
            assertEquals(23, provider.getChapterCommentSummary("42", "42").commentValue().bookReviewCount)
            val page = provider.getBookReviews("42").commentValue()
            assertEquals("2", page.nextCursor)
            assertEquals(23, page.totalCount)
            val root = page.items.single()
            assertEquals("28:97", root.id)
            assertEquals("话题\n\n摘要", root.content)
            assertEquals("读者", root.author)
            assertEquals(8, root.likes)
            assertTrue(root.canLoadMoreReplies && root.hasReplies)
            assertFalse(provider.getBookReviews("42", page.nextCursor).commentValue().hasMore)
            val replies = provider.getCommentReplies("42", "42", root.id, cursor = "2").commentValue()
            assertEquals("访客", replies.items.single().author)
            assertEquals(4, replies.items.single().likes)
            assertEquals("3", replies.nextCursor)
            assertTrue(provider.getCommentReplies("42", "42", root.id, cursor = replies.nextCursor).commentValue().items.isEmpty())
            assertTrue(provider.getCommentReplies("42", "42", "97") is SourceResult.Error)

            val search = server.takeRequest().requestUrl!!
            assertEquals("/ck/book/search", search.encodedPath)
            assertEquals("测试书", search.queryParameter("keyword"))
            assertEquals("10", search.queryParameter("num"))
            for (pageNumber in listOf(1, 1, 2)) {
                val url = server.takeRequest().requestUrl!!
                assertEquals("/ck/group/thread", url.encodedPath)
                assertEquals(listOf("0", "$pageNumber", "20", "42"), listOf("type", "page", "num", "bookId").map(url::queryParameter))
            }
            val reply = server.takeRequest().requestUrl!!
            assertEquals("/ck/thread/97/reply", reply.encodedPath)
            assertEquals("28", reply.queryParameter("groupId"))
            assertEquals("2", reply.queryParameter("page"))
        }
    }
}
