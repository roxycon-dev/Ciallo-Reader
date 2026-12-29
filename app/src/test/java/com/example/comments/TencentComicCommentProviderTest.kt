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
class TencentComicCommentProviderTest {
    @Test fun searchesCardsAndParsesPrefixedDiscussionAndReplyFragments() = runBlocking {
        MockWebServer().use { server ->
            val provider = TencentComicCommentProvider(OkHttpClient(), server.url("/"), 0)
            server.enqueue(MockResponse().setBody("""<ul class="mod_book_list"><li>
                <a class="mod_book_cover" href="/Comic/comicInfo/id/42" title="封面"><img data-original="//cover.example/a" src="/placeholder"></a>
                <h4 class="mod_book_name"><a href="/Comic/comicInfo/id/42">漫画</a></h4>
                <p class="mod_book_author">作者：画家</p><p class="mod_book_desc">简介</p></li></ul>"""))
            val book = provider.searchBooks(" 漫画 ").commentValue().single()
            assertEquals(listOf("42", "漫画", "画家", "https://cover.example/a", "简介"),
                listOf(book.bookId, book.title, book.author, book.coverUrl, book.intro))
            assertEquals("42", provider.getChapters("42").commentValue().single().chapterId)
            val thread = """2<div class="comment-list-content-wr" data-c="123">
                <span class="comment-content-name">读者</span><p class="comment-content-detail">好看 &amp; 有趣</p>
                <span class="comment-zan-num">赞 12</span><span class="comment-time">今天</span>
                <button class="comment-reply-btn">回复 (3)</button></div>"""
            server.enqueue(MockResponse().setBody(thread))
            server.enqueue(MockResponse().setBody(thread))
            server.enqueue(MockResponse().setBody("2<div class='empty'></div>"))
            server.enqueue(MockResponse().setBody(""" 3<div class="comment-reply-main-wr" data-c="456">
                <span class="comment-reply-name">访客</span><div class="comment-reply-content">值得一看</div>
                <span class="comment-reply-time">刚刚</span></div>"""))
            assertEquals(1, provider.getChapterCommentSummary("42", "42").commentValue().bookReviewCount)
            val page = provider.getBookReviews("42").commentValue()
            val row = page.items.single()
            assertEquals(listOf("123", "读者", "好看 & 有趣", "今天"), listOf(row.id, row.author, row.content, row.createdAtText))
            assertEquals(12, row.likes)
            assertEquals(3, row.replyCount)
            assertTrue(row.canLoadMoreReplies && row.hasReplies)
            assertEquals("2", page.nextCursor)
            assertFalse(provider.getBookReviews("42", page.nextCursor).commentValue().hasMore)
            val reply = provider.getCommentReplies("42", "42", row.id, cursor = "2").commentValue().items.single()
            assertEquals(listOf("456", "访客", "值得一看", "刚刚"), listOf(reply.id, reply.author, reply.content, reply.createdAtText))

            assertEquals("/Comic/searchList/search/%E6%BC%AB%E7%94%BB", server.takeRequest().path)
            val requests = List(4) { server.takeRequest() }
            for (request in requests) {
                assertEquals("https://ac.qq.com/Comic/comicInfo/id/42", request.getHeader("Referer"))
                assertEquals("XMLHttpRequest", request.getHeader("X-Requested-With"))
                assertEquals("1", request.requestUrl?.queryParameter("type"))
                assertEquals("0", request.requestUrl?.queryParameter("hd"))
            }
            assertEquals(listOf("1", "1", "2", "2"), requests.map { it.requestUrl?.queryParameter("page") })
            assertEquals(listOf("42", "42", "42"), requests.take(3).map { it.requestUrl?.queryParameter("targetId") })
            val replies = requests.last().requestUrl!!
            assertEquals("/Community/loadComment", replies.encodedPath)
            assertEquals("42", replies.queryParameter("comic_id"))
            assertEquals("123", replies.queryParameter("topic_id"))
        }
    }
}
