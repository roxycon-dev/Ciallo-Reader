package com.example.comments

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
class JjwxcCommentProviderTest {
    @Test fun gb18030SearchParsesResultsAndDeduplicatesBookIds() = runBlocking {
        MockWebServer().use { server ->
            val charset = Charset.forName("GB18030")
            val html = """
                <table><tr><td><div id="search_result">
                  <div><h3 class="title"><a href="/onebook.php?novelid=10"><b>测试书</b></a></h3>
                    <div class="intro">这是简介。<a href="/oneauthor.php?authorid=2">作者</a></div></div>
                  <div><h3 class="title"><a href="/onebook.php?novelid=11">测试书</a></h3>
                    <div class="intro"><a href="/oneauthor.php?authorid=3">另一位作者</a></div></div>
                  <div><h3 class="title"><a href="/onebook.php?novelid=10&amp;t=1">重复条目</a></h3></div>
                </div></td></tr></table>
            """.trimIndent()
            server.enqueue(MockResponse().setBody(Buffer().write(html.toByteArray(charset))))
            val books = provider(server).searchBooks("测试书").commentValue()
            assertEquals(listOf("10", "11"), books.map { it.bookId })
            assertEquals(CommentRemoteBook("jjwxc", "晋江文学城", "10", "测试书", "作者", intro = "这是简介。作者"), books.first())
            assertEquals("另一位作者", books.last().author)
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/search.php?kw=%B2%E2%CA%D4%CA%E9&t=1", request.path)
            assertNull(request.getHeader("Authorization"))
        }
    }

    @Test fun catalogueSkipsVolumeRowsWithoutRenumberingChapterIds() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""
                {"chapterlist":[
                  {"chapterid":"1","chaptertype":"0","chaptername":"第一章 雨"},
                  {"chapterid":"2","chaptertype":"1","chaptername":"第二卷"},
                  {"chapterid":"3","chaptertype":"0","chaptername":"第二章 雪"}
                ]}
            """.trimIndent()))
            val chapters = provider(server).getChapters("10").commentValue()
            assertEquals(listOf(CommentRemoteChapter("1", "第一章 雨", 0), CommentRemoteChapter("3", "第二章 雪", 1)), chapters)
            assertEquals("/androidapi/chapterList?novelId=10&more=0&whole=1", server.takeRequest().path)
        }
    }

    @Test fun chapterPagesIncludeQuotedCommentsAndInlineReplies() = runBlocking {
        MockWebServer().use { server ->
            val response = """
                {"data":{"commentTotal":"3","commentList":[
                  {"commentId":"100","commentAuthor":"甲","commentBody":"段评内容","paragraph_id":"p1",
                   "paragraph_content":"这是一段正文","commentDate":"2026-12-28","agreenum":"8",
                   "userCover":"https://example.com/a.jpg","isAuthor":1,"replyTotal":"4",
                   "replyAll":[{"replyId":"101","replyAuthor":"乙","replyBody":"回复内容","replyDate":"2026-12-28","agreenum":"2"}]},
                  {"commentId":"102","commentAuthor":"丙","commentBody":"章评内容"}
                ]}}
            """.trimIndent()
            server.enqueue(MockResponse().setBody(response))
            server.enqueue(MockResponse().setBody(response))
            server.enqueue(MockResponse().setBody("""
                {"data":{"commentTotal":3,"commentList":[{"commentId":103,"commentBody":"第二页"}]}}
            """.trimIndent()))
            val provider = provider(server)
            val summary = provider.getChapterCommentSummary("10", "1").commentValue()
            assertEquals(3, summary.chapterCommentCount)
            assertEquals(listOf(ParagraphCommentSummary(null, "这是一段正文", 1)), summary.paragraphSummaries)
            assertEquals(listOf("100"), summary.quotedComments.map { it.id })
            assertTrue(summary.highlights.isEmpty())
            val anchor = CommentMatcher.anchorParagraphs(listOf("序言", "这一段包含这是一段正文。"), summary, false)
            assertEquals(1, anchor.getValue(1).totalCount)
            assertEquals(summary, CommentJson.summary(CommentJson.summary(summary), "jjwxc", "晋江文学城", "10", "1"))

            val page = provider.getChapterComments("10", "1").commentValue()
            assertEquals(listOf("100", "102"), page.items.map { it.id })
            val comment = page.items.first()
            assertEquals(8, comment.likes)
            assertTrue(comment.isAuthor)
            assertEquals(4, comment.replyCount)
            assertEquals(NovelCommentReply("101", "乙", content = "回复内容", likes = 2, createdAtText = "2026-12-28"),
                comment.replies.single())
            assertTrue(comment.hasReplies)
            assertTrue(comment.canLoadMoreReplies)
            assertEquals("2", page.nextCursor)
            assertTrue(page.hasMore)
            val last = provider.getChapterComments("10", "1", page.nextCursor).commentValue()
            assertEquals("103", last.items.single().id)
            assertFalse(last.hasMore)
            repeat(2) { assertEquals("0", server.takeRequest().requestUrl?.queryParameter("offset")) }
            val request = checkNotNull(server.takeRequest().requestUrl)
            assertEquals("/comment/getCommentList", request.encodedPath)
            assertEquals("2", request.queryParameter("offset"))
            assertEquals("20", request.queryParameter("limit"))
            assertEquals("353", request.queryParameter("versionCode"))
        }
    }

    @Test fun loadsAndPaginatesCommentRepliesWithDesktopUserAgent() = runBlocking {
        MockWebServer().use { server ->
            val firstBatch = (1..20).joinToString(",") {
                """{"replyId":"$it","replyAuthor":"读者$it","replyBody":"回复$it","replyDate":"1天前","agreenum":"$it"}"""
            }
            server.enqueue(MockResponse().setBody("""{"code":200,"data":[$firstBatch]}"""))
            server.enqueue(MockResponse().setBody("""{"code":200,"data":{"replyList":[
                {"replyId":"21","replyAuthor":"末页","replyBody":"最后一条","replyDate":"刚刚","agreenum":"0"}]}}"""))
            val provider = provider(server)
            val p1 = provider.getCommentReplies("10", "1", "100").commentValue()
            assertEquals(20, p1.items.size)
            assertEquals("20", p1.nextCursor)
            val p2 = provider.getCommentReplies("10", "1", "100", cursor = p1.nextCursor).commentValue()
            assertEquals("21", p2.items.single().id)
            assertNull(p2.nextCursor)

            val r1 = server.takeRequest()
            assertEquals("/comment/getReplyList", r1.requestUrl?.encodedPath)
            assertEquals("10", r1.requestUrl?.queryParameter("novelId"))
            assertEquals("100", r1.requestUrl?.queryParameter("commentId"))
            assertEquals("20", r1.requestUrl?.queryParameter("limit"))
            assertEquals("0", r1.requestUrl?.queryParameter("offset"))
            assertEquals("353", r1.requestUrl?.queryParameter("versionCode"))
            assertEquals(COMMENT_DESKTOP_USER_AGENT, r1.getHeader("User-Agent"))
            val r2 = server.takeRequest()
            assertEquals("20", r2.requestUrl?.queryParameter("offset"))
        }
    }

    private fun provider(server: MockWebServer) =
        JjwxcCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 0L }
}
