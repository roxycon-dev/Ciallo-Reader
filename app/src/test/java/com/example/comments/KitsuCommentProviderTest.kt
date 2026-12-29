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
class KitsuCommentProviderTest {
    @Test fun selectsMatchingTitleAndJoinsReviewAuthorsWithOffsetPaging() = runBlocking {
        MockWebServer().use { server ->
            val provider = KitsuCommentProvider(OkHttpClient(), server.url("/"), 0)
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"42","attributes":{"canonicalTitle":"Hoshi",
                "titles":{"ja_jp":"星の話","en":"Story of a Star","en_jp":"Hoshi no Hanashi"},
                "synopsis":"A story","posterImage":{"small":"https://example.org/poster"}}}]}"""))
            val book = provider.searchBooks("story of a star").commentValue().single()
            assertEquals("Story of a Star", book.title)
            assertEquals("https://example.org/poster", book.coverUrl)
            assertEquals("42", provider.getChapters("42").commentValue().single().chapterId)

            val reviews = """{"data":[${review(1, 20)},${review(2, 15)}],"meta":{"count":41},
                "links":{"next":"https://ignored.example/foreign"},"included":[
                {"id":"5","type":"users","attributes":{"name":"Reader","avatar":{"medium":"https://example.org/avatar"}}},
                {"id":"5","type":"manga","attributes":{"name":"Wrong"}}]}"""
            server.enqueue(MockResponse().setBody(reviews))
            server.enqueue(MockResponse().setBody(reviews))
            server.enqueue(MockResponse().setBody("""{"data":[${review(3, 1)},${review(4, 0)}],"links":{"next":null}}"""))
            assertEquals(41, provider.getChapterCommentSummary("42", "42").commentValue().bookReviewCount)
            val page = provider.getBookReviews("42").commentValue()
            assertEquals(listOf(10, 7), page.items.map { it.ratingOutOfTen })
            assertEquals(41, page.totalCount)
            assertEquals("2", page.nextCursor)
            val row = page.items.first()
            assertEquals("Reader", row.author)
            assertEquals("https://example.org/avatar", row.avatarUrl)
            assertEquals("2026-12-29", row.createdAtText)
            assertEquals(2, row.likes)
            val last = provider.getBookReviews("42", page.nextCursor).commentValue()
            assertEquals(listOf(1, null), last.items.map { it.ratingOutOfTen })
            assertFalse(last.hasMore)
            assertTrue(provider.getBookReviews("42", "-1") is SourceResult.Error)

            val search = server.takeRequest()
            assertEquals("/api/edge/manga", search.requestUrl?.encodedPath)
            assertEquals("story of a star", search.requestUrl?.queryParameter("filter[text]"))
            assertEquals("application/vnd.api+json", search.getHeader("Accept"))
            for (offset in listOf("0", "0", "2")) {
                val request = server.takeRequest()
                assertEquals("/api/edge/manga/42/reviews", request.requestUrl?.encodedPath)
                assertEquals(offset, request.requestUrl?.queryParameter("page[offset]"))
                assertEquals("20", request.requestUrl?.queryParameter("page[limit]"))
                assertEquals("user", request.requestUrl?.queryParameter("include"))
            }
        }
    }

    private fun review(id: Int, rating: Int) = """{"id":"$id","attributes":{"content":"Review","rating":$rating,
        "likesCount":2,"createdAt":"2026-12-29T08:00:00Z"},"relationships":{"user":{"data":{"id":"5"}}}}"""
}
