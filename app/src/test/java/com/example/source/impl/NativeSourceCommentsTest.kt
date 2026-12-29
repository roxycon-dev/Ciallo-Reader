package com.example.source.impl

import com.example.comments.*
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class NativeSourceCommentsTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun qidianNativeSourceUsesNumericChapterIdsAndRoutesCommentPages() = runBlocking {
        MockWebServer().use { server ->
            val source = QidianNovelSource(RuntimeEnvironment.getApplication(), localClient(server))
            assertTrue(source.supportsNovelComments)
            server.enqueue(MockResponse().setBody("catalog").addHeader("Set-Cookie", "_csrfToken=test; Path=/"))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"list":[
                {"paragraphId":-1,"textCount":5},{"paragraphId":1,"textCount":4}]}}"""))
            server.enqueue(MockResponse().setBody("""<script id="vite-plugin-ssr_pageContext">
                {"pageContext":{"pageProps":{"pageData":{"seoBookCirclePost":{"bookCirclePostCount":7,
                "bookCirclePostList":[{"postId":1,"userName":"Book reader","title":"Book review"}]}}}}}</script>"""))
            repeat(2) {
                server.enqueue(MockResponse().setBody("""{"code":0,"data":{"list":[{"reviewId":10,"content":"A comment"}]}}"""))
            }
            val summary = source.getChapterCommentSummary("10", "10/31").commentValue()
            assertEquals("31", summary.remoteChapterId)
            assertEquals(5, summary.chapterCommentCount)
            assertEquals(7, summary.bookReviewCount)
            assertEquals("10", source.getParagraphComments("10", "10/31", 0).commentValue().items.single().id)
            assertEquals("10", source.getChapterComments("10", "10/31").commentValue().items.single().id)
            assertEquals("Book review", source.getBookReviews("10").commentValue().items.single().content)
            val requests = List(5) { requireNotNull(server.takeRequest(3, TimeUnit.SECONDS)) }
            assertEquals(listOf("31", "31", "31"), listOf(1, 3, 4).map { requests[it].requestUrl?.queryParameter("chapterId") })
            assertEquals("1", requests[3].requestUrl?.queryParameter("paragraphId"))
            assertEquals("-1", requests[4].requestUrl?.queryParameter("paragraphId"))
        }
    }

    @Test fun qidianRepositoryShortcutUsesTheNativeIdWithoutMatchingTheCatalog() = runBlocking {
        MockWebServer().use { server ->
            val provider = QidianCommentProvider(OkHttpClient(), server.url("/"), 0,
                readCookies = { "_csrfToken=stored" }) { 100L }
            val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
                CommentCacheStore(directory.root.resolve("cache.json")), listOf(provider))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"list":[
                {"paragraphId":1,"textCount":4},{"paragraphId":2,"textCount":1},{"paragraphId":3,"textCount":2}]}}"""))
            server.enqueue(MockResponse().setBody("""<script id="vite-plugin-ssr_pageContext">
                {"pageContext":{"pageProps":{"pageData":{}}}}</script>"""))
            val bundle = repository.loadChapterSummary("book", "Book", "Author", 100, "第一章 雨",
                listOf("第一章 雨", "甲正文", "乙正文", "丙正文"), "qidian", "10", "10/31")
            assertTrue(bundle.isNativeSource)
            assertEquals("31", bundle.summary?.remoteChapterId)
            assertEquals(setOf(1, 2, 3), bundle.paragraphs.keys)
            val request = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/majax/chapterReview/reviewSummary", request.requestUrl?.encodedPath)
            assertEquals("31", request.requestUrl?.queryParameter("chapterId"))
            assertEquals("_csrfToken=stored", request.getHeader("Cookie"))
        }
    }

    @Test fun wenku8LibraryDelegatesReviewsAndRepliesToItsForumProvider() = runBlocking {
        MockWebServer().use { server ->
            val source = Wenku8LibrarySource(RuntimeEnvironment.getApplication(), client = localClient(server))
            assertTrue(source.supportsNovelComments)
            repeat(2) {
                server.enqueue(MockResponse().setBody("""<table class="grid"><tr>
                    <td><a href="reviewshow.php?rid=901">Book review</a></td><td>1/10</td><td>Reader</td>
                    </tr></table>"""))
            }
            server.enqueue(MockResponse().setBody("""<table class="grid"><tr><td class="odd">Reader</td>
                <td>Forum reply</td></tr></table>"""))
            assertEquals(1, source.getChapterCommentSummary("10", "chapter").commentValue().bookReviewCount)
            assertEquals("901", source.getBookReviews("10").commentValue().items.single().id)
            assertEquals("Forum reply", source.getCommentReplies("10", "chapter", "901").commentValue().items.single().content)
            assertEquals(listOf("/modules/article/reviews.php?aid=10&page=1", "/modules/article/reviews.php?aid=10&page=1",
                "/modules/article/reviewshow.php?rid=901&page=1"), List(3) { server.takeRequest(3, TimeUnit.SECONDS)?.path })
        }
    }

    @Test fun ihuabenDelegatesSummaryAndReviewsToItsBookCommentProvider() = runBlocking {
        MockWebServer().use { server ->
            val source = PublicNovelSource(RuntimeEnvironment.getApplication(), PublicNovelSite.IHUABEN, server.url("/"), OkHttpClient())
            assertTrue(source.supportsNovelComments)
            repeat(2) {
                server.enqueue(MockResponse().setBody("""{"code":0,"data":[{"id":10,"content":"Book review"}]}"""))
            }
            assertEquals(1, source.getChapterCommentSummary("18", "chapter").commentValue().bookReviewCount)
            assertEquals("Book review", source.getBookReviews("18").commentValue().items.single().content)
            assertEquals(List(2) { "/book/comment/getFirstComments?bookId=18&page=1&size=20" },
                List(2) { server.takeRequest(3, TimeUnit.SECONDS)?.path })
        }
    }

    private fun localClient(server: MockWebServer) = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            val url = server.url("/").newBuilder().encodedPath(request.url.encodedPath)
                .encodedQuery(request.url.encodedQuery).build()
            chain.proceed(request.newBuilder().url(url).build())
        }.build()
}
