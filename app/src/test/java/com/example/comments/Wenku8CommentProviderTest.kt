package com.example.comments

import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.Charset

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class Wenku8CommentProviderTest {
    @Test fun searchesThePublicBookIndexAndCleansSynopsisHtml() = runBlocking {
        MockWebServer().use { server ->
            val provider = Wenku8CommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 100L }
            server.enqueue(MockResponse().setBody("""{"items":[
                {"id":123,"title":"轻小说","author":"作家","coverUrl":"/img/cover.jpg","synopsis":"<p>简介 &amp; 花絮</p>"},
                {"id":"bad","title":"无效"},{"aid":"124","title":"第二本"}
            ]}"""))
            val books = provider.searchBooks("轻小说").commentValue()
            assertEquals(listOf("123", "124"), books.map { it.bookId })
            assertEquals("作家", books.first().author)
            assertEquals("https://wenku8.ywy.moe/img/cover.jpg", books.first().coverUrl)
            assertEquals("简介 & 花絮", books.first().intro)
            val request = server.takeRequest()
            assertEquals("/api/books", request.requestUrl?.encodedPath)
            assertEquals("轻小说", request.requestUrl?.queryParameter("q"))
            assertEquals("1", request.requestUrl?.queryParameter("page"))
            assertEquals("10", request.requestUrl?.queryParameter("limit"))
            assertEquals("https://wenku8.ywy.moe/", request.getHeader("Referer"))
            assertEquals(COMMENT_DESKTOP_USER_AGENT, request.getHeader("User-Agent"))
            assertNull(request.getHeader("Authorization"))
        }
    }

    @Test fun readsGb18030ThreadTitlesAndPaginatesTheForum() = runBlocking {
        MockWebServer().use { server ->
            val provider = Wenku8CommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 100L }
            val firstPage = """<table class="grid"><tr><th>主题</th></tr>
                <tr><td>置顶</td><td><a href="reviewshow.php?rid=901">聊聊结局</a></td>
                    <td>12/345</td><td><a href="userpage.php?id=4">论坛读者</a></td><td>2025-03-08</td></tr>
                </table><a href="reviews.php?aid=123&amp;page=2">下一页</a>"""
            server.enqueue(gb(firstPage))
            server.enqueue(gb(firstPage))
            server.enqueue(gb("""<table class="grid"><tr><td><a href="reviewshow.php?rid=902">末页帖子</a></td>
                <td>0/80</td><td>匿名读者</td><td>2025-03-09</td></tr></table>
                <a href="reviews.php?aid=999&amp;page=3">另一本书</a>"""))
            val chapter = provider.getChapters("123").commentValue().single()
            assertEquals("吐槽吧书评", chapter.title)
            assertEquals(1, provider.getChapterCommentSummary("123", chapter.chapterId).commentValue().bookReviewCount)
            val first = provider.getBookReviews("123").commentValue()
            val thread = first.items.single()
            assertEquals("901", thread.id)
            assertEquals("聊聊结局", thread.content)
            assertEquals("论坛读者", thread.author)
            assertEquals("2025-03-08", thread.createdAtText)
            assertEquals(12, thread.replyCount)
            assertTrue(thread.isHot)
            assertTrue(thread.canLoadMoreReplies)
            assertEquals("2", first.nextCursor)
            val last = provider.getBookReviews("123", first.nextCursor).commentValue()
            assertNull(last.nextCursor)
            assertEquals("匿名读者", last.items.single().author)
            assertTrue(last.items.single().canLoadMoreReplies)
            for (page in listOf(1, 1, 2)) {
                val request = server.takeRequest()
                assertEquals("/modules/article/reviews.php?aid=123&page=$page", request.path)
                assertEquals(COMMENT_DESKTOP_USER_AGENT, request.getHeader("User-Agent"))
            }
        }
    }

    @Test fun loadsTheOriginalPostAndReplyPagesWithoutQuoteHeaders() = runBlocking {
        MockWebServer().use { server ->
            val provider = Wenku8CommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 100L }
            server.enqueue(gb("""<table class="grid"><tr><td class="odd"><a href="userpage.php?id=10">楼主</a></td>
                <td class="even">发表于 2025-03-08 09:12<br><p>首帖正文</p><p>第二段</p></td></tr></table>
                <table class="grid"><tr><td class="odd">沙发</td><td class="even">
                    引用自楼主<br><blockquote>引用的旧正文</blockquote><div>第一条回复</div>
                </td></tr></table><a class="next" href="reviewshow.php?rid=901&amp;page=2">下一页</a>"""))
            server.enqueue(gb("""<table class="grid"><tr><td class="even">新读者</td>
                <td class="odd">第二页回复</td></tr></table>"""))
            val first = provider.getCommentReplies("123", "123", "901").commentValue()
            assertEquals(listOf("楼主", "沙发"), first.items.map { it.author })
            assertEquals("2025-03-08 09:12", first.items.first().createdAtText)
            assertEquals(listOf("首帖正文", "第二段"), first.items.first().content.lines().filter(String::isNotBlank))
            assertEquals("第一条回复", first.items[1].content)
            assertEquals("2", first.nextCursor)
            val second = provider.getCommentReplies("123", "123", "901", cursor = first.nextCursor).commentValue()
            assertEquals("第二页回复", second.items.single().content)
            assertNull(second.nextCursor)
            assertEquals(3, (first.items + second.items).map { it.id }.toSet().size)
            for (page in listOf(1, 2)) {
                val request = server.takeRequest()
                assertEquals("/modules/article/reviewshow.php?rid=901&page=$page", request.path)
                assertEquals(COMMENT_DESKTOP_USER_AGENT, request.getHeader("User-Agent"))
            }
            assertTrue(provider.getCommentReplies("123", "123", "../901") is SourceResult.Error)
            assertEquals(2, server.requestCount)
        }
    }

    private fun gb(html: String) = MockResponse().setBody(Buffer().writeString(html, Charset.forName("GB18030")))
}
