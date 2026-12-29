package com.example.comments

import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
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
@Config(manifest = Config.NONE, sdk = [33])
class AniListCommentProviderTest {
    @Test fun searchesMangaAndLightNovelsWithTheBestLocalTitle() = runBlocking {
        val keywords = mutableListOf<String>()
        val provider = provider { request ->
            assertTrue(request.getString("query").contains("type: MANGA"))
            keywords += request.getJSONObject("variables").getString("q")
            200 to """{"data":{"Page":{"media":[
                {"id":11,"format":"MANGA","title":{"native":"雨の物語","english":"Rain Story","romaji":"雨的故事"},
                 "coverImage":{"medium":"https://images.example/rain.jpg"},
                 "description":"Rain<br><i>and wind</i> &amp; clouds",
                 "staff":{"nodes":[{"name":{"native":"作者甲","full":"First"}},
                   {"name":{"native":null,"full":"Second"}},{"name":{"native":"作者甲"}},{"name":null}]}},
                {"id":12,"format":"NOVEL","title":{"native":null,"english":"Rain Story Novel","romaji":"Ame no Monogatari"}}
            ]}}}"""
        }
        val (manga, novel) = provider.searchBooks("雨的故事").commentValue()
        assertEquals(listOf("11", "12"), listOf(manga.bookId, novel.bookId))
        assertEquals("雨的故事", manga.title)
        assertEquals("作者甲 / Second", manga.author)
        assertEquals("Rain and wind & clouds", manga.intro)
        assertEquals("https://images.example/rain.jpg", manga.coverUrl)
        assertEquals("雨の物語", provider.searchBooks("雨の物語").commentValue().first().title)
        assertEquals(listOf("Rain Story", "Rain Story Novel"),
            provider.searchBooks("Rain Story").commentValue().map { it.title })
        assertEquals("Rain Story", provider.searchBooks("Rain Stories").commentValue().first().title)
        assertEquals(listOf("雨的故事", "雨の物語", "Rain Story", "Rain Stories"), keywords)
    }

    @Test fun mapsReviewPagesWithUtcDatesRatingsAndCleanText() = runBlocking {
        val requestedPages = mutableListOf<Int>()
        val provider = provider { request ->
            assertTrue(request.getString("query").contains("sort: RATING_DESC"))
            val variables = request.getJSONObject("variables")
            assertTrue(variables.get("id") is Number)
            assertEquals(11, variables.getInt("id"))
            val page = variables.getInt("page")
            requestedPages += page
            200 to """{"data":{"Media":{"reviews":{"pageInfo":{"hasNextPage":@more,"total":27},
                "nodes":[{"id":45,"summary":"~~~ First impression ___","body":"~!Spoiler!~\n\n\nimg200(https://x)\nMore text",
                    "rating":9,"score":85,"createdAt":86401,
                    "user":{"name":"Reader","avatar":{"medium":"https://images.example/avatar.jpg"}}},
                    {"id":46,"body":"Another review","rating":-3,"score":0,"user":null},
                    {"id":47,"summary":"img(https://x)~~~","body":null}]}}}}"""
                .replace("@more", (page == 1).toString())
        }
        val first = provider.getBookReviews("11", null).commentValue()
        assertEquals(2, first.items.size)
        val (review, guest) = first.items
        assertEquals("45", review.id)
        assertEquals("Reader", review.author)
        assertEquals("https://images.example/avatar.jpg", review.avatarUrl)
        assertEquals("First impression\n\nSpoiler\n\nMore text", review.content)
        assertEquals(9, review.likes)
        assertEquals(9, review.ratingOutOfTen)
        assertEquals("1970-01-02", review.createdAtText)
        assertEquals("AniList", guest.author)
        assertEquals(0, guest.likes)
        assertNull(guest.ratingOutOfTen)
        assertEquals(27, first.totalCount)
        assertTrue(first.hasMore)
        assertEquals("2", first.nextCursor)
        val last = provider.getBookReviews("11", first.nextCursor).commentValue()
        assertFalse(last.hasMore)
        assertNull(last.nextCursor)
        val summary = provider.getChapterCommentSummary("11", "").commentValue()
        assertEquals(27, summary.bookReviewCount)
        assertEquals("11", summary.remoteChapterId)
        assertEquals("11", provider.getChapters("11").commentValue().single().chapterId)
        assertEquals(listOf(1, 2, 1), requestedPages)
    }

    @Test fun treatsHttpAndGraphqlFailuresAsErrors() = runBlocking {
        val http = provider { 503 to "{}" }
        val httpError = http.searchBooks("Rain") as SourceResult.Error
        assertTrue(httpError.exception is SourceException.NetworkError)
        val graphql = provider { 200 to """{"data":{"Media":null},"errors":[{"message":"Not Found"}]}""" }
        val apiError = graphql.getBookReviews("11", null) as SourceResult.Error
        assertTrue(apiError.exception is SourceException.ParseError)
        val noNetwork = provider { error("Invalid IDs should be rejected before requesting") }
        assertTrue(noNetwork.getBookReviews("2147483648", null) is SourceResult.Error)
    }

    private fun provider(respond: (JSONObject) -> Pair<Int, String>): AniListCommentProvider {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("POST", request.method)
            assertEquals("https://anilist.example/graphql", request.url.toString())
            assertEquals("application/json", request.header("Accept"))
            val body = requireNotNull(request.body)
            assertEquals("application/json", body.contentType()?.toString())
            val (status, response) = respond(JSONObject(Buffer().also(body::writeTo).readUtf8()))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                .message("fixture").body(response.toResponseBody()).build()
        }.build()
        return AniListCommentProvider(client, "https://anilist.example/graphql")
    }
}
