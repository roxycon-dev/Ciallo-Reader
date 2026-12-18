package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceException
import com.example.source.LoginCredential
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AnonymousNovelAccessTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val publicText = "This original public test story describes a small boat resting by the river."

    private fun mock(respond: (String) -> Pair<Int, String>): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            val (code, body) = respond(request.url.encodedPath)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
                .message("fixture").body(body.toResponseBody()).build()
        }.build()

    @Test fun aliceStopsAtDenialWithoutAlternateHtml() = runBlocking {
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit()
            .putString("domain", "allowed.example").putLong("timestamp", System.currentTimeMillis()).commit()
        val paths = mutableListOf<String>()
        val client = mock { path -> paths += path; 403 to "" }
        val auth = object : AliceSwAuthStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) = Unit
            override fun remove(key: String) = Unit
        }
        val source = AliceSwSource(context, AliceSwEndpoints(context, client), client, auth)
        assertTrue((source.search("Original") as SourceResult.Error).exception is SourceException.LoginError)
        assertTrue((source.getChapterText("123") as SourceResult.Error).exception is SourceException.LoginError)
        assertEquals(listOf("/api/v1/search", "/api/v1/chapters/123"), paths)
    }

    @Test fun copyStopsAtDenialAndMalformedSuccessIsNotEmpty() = runBlocking {
        val paths = mutableListOf<String>()
        val denied = mock { paths += it; 403 to "" }
        assertTrue(CopyMangaNovelSource(context, denied).search("Original") is SourceResult.Error)
        assertEquals(listOf("/api/v3/search/books"), paths)
        val malformed = mock { 200 to """{"code":200,"results":{}}""" }
        assertTrue(CopyMangaNovelSource(context, malformed).search("Original") is SourceResult.Error)
        val empty = mock { 200 to """{"code":200,"results":{"list":[]}}""" }
        assertTrue((CopyMangaNovelSource(context, empty).search("Original") as SourceResult.Success).data.isEmpty())
    }

    @Test fun copyNestedNumericLockCannotReadContent() = runBlocking {
        assertTrue(CopyMangaNovelParser.volume(JSONObject("""{"volume":{"is_lock":1}}"""), "sample", "v1").locked)
        val paths = mutableListOf<String>()
        val client = mock { path ->
            paths += path
            200 to """{"code":200,"results":{"volume":{"is_lock":1,"txt_addr":"https://unused.example/title.txt"}}}"""
        }
        assertTrue(CopyMangaNovelSource(context, client).getChapterText("sample::v1") is SourceResult.Error)
        assertEquals(listOf("/api/v3/book/sample/volume/v1"), paths)
    }

    @Test fun alicePublicStorySearchThroughReading() = runBlocking {
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit()
            .putString("domain", "allowed.example").putLong("timestamp", System.currentTimeMillis()).commit()
        val paths = mutableListOf<String>()
        val client = mock { path ->
            paths += path
            200 to when (path) {
                "/api/v1/search" -> """{"data":{"items":[{"id":777,"title":"Original River","author":"Fixture"}]}}"""
                "/api/v1/books/777" -> """{"data":{"id":777,"title":"Original River","author":"Fixture"}}"""
                "/api/v1/books/777/chapters" -> """{"data":[{"chapter_no":"101","title":"River"}]}"""
                "/api/v1/chapters/101" -> """{"data":{"can_read":true,"content":"<p>$publicText</p>"}}"""
                else -> error("Unexpected request $path")
            }
        }
        val auth = object : AliceSwAuthStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) = Unit
            override fun remove(key: String) = Unit
        }
        val source = AliceSwSource(context, AliceSwEndpoints(context, client), client, auth)
        val hit = source.search("Original River").getOrNull()!!.single()
        val detail = source.getDetail(hit.id).getOrNull()!!
        assertEquals("Original River", detail.title)
        val chapter = source.getChapters(detail.id).getOrNull()!!.single()
        assertEquals(publicText, source.getChapterText(chapter.id).getOrNull())
        assertTrue(source.getDownloadInfo(hit.id).getOrNull()!!.url.endsWith("#${AliceSwSource.EPUB_MARKER}"))
        assertEquals(listOf("/api/v1/search", "/api/v1/books/777", "/api/v1/books/777/chapters", "/api/v1/chapters/101"), paths)
    }

    @Test fun aliceApiRequiresActualSearchListAndHonorsNumericReadDeny() {
        val base = "https://allowed.example"
        assertTrue(AliceSwParser.searchFromApi(JSONObject("""{"data":{"items":[]}}"""), "alicesw", base).isEmpty())
        for (response in listOf("""{"data":{}}""", """{"data":{"items":[{}]}}""")) {
            assertThrows(SourceException.ParseError::class.java) {
                AliceSwParser.searchFromApi(JSONObject(response), "alicesw", base)
            }
        }
        assertThrows(SourceException.ParseError::class.java) {
            AliceSwParser.chapterTextFromApi(JSONObject("""{"data":{"can_read":0,"content":"$publicText"}}"""))
        }
    }

    @Test fun aliceAccessOnlyPasswordLoginCannotRefreshAsPriorAccount() = runBlocking {
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit()
            .putString("domain", "allowed.example").putLong("timestamp", System.currentTimeMillis()).commit()
        val paths = mutableListOf<String>()
        val client = mock { path ->
            paths += path
            when (path) {
                "/api/v1/auth/captcha" -> 200 to """{"data":{"captcha_id":"fixture-cap","image":"AQID"}}"""
                "/api/v1/auth/login" -> 200 to """{"data":{"access_token":"new-fixture-access"}}"""
                "/api/v1/chapters/123" -> 401 to """{"code":"UNAUTHORIZED"}"""
                else -> error("Unexpected request $path")
            }
        }
        val secrets = mutableMapOf(
            AliceSwSource.SECRET_ACCESS_TOKEN to "old-fixture-access",
            AliceSwSource.SECRET_REFRESH_TOKEN to "old-fixture-refresh",
        )
        val auth = object : AliceSwAuthStore {
            override fun read(key: String): String? = secrets[key]
            override fun write(key: String, value: String) { secrets[key] = value }
            override fun remove(key: String) { secrets.remove(key) }
        }
        val source = AliceSwSource(context, AliceSwEndpoints(context, client), client, auth)
        val captcha = source.fetchLoginCaptcha().getOrNull()!!
        assertEquals(SourceResult.Success(true), source.login(LoginCredential(
            username = "fixture@example.invalid", password = "fixture",
            extraData = mapOf(LoginCredential.EXTRA_CAPTCHA_ID to captcha.id, LoginCredential.EXTRA_CAPTCHA_ANSWER to "AB12"),
        )))
        assertEquals("new-fixture-access", secrets[AliceSwSource.SECRET_ACCESS_TOKEN])
        assertFalse(secrets.containsKey(AliceSwSource.SECRET_REFRESH_TOKEN))
        assertTrue(source.getChapterText("123") is SourceResult.Error)
        assertEquals(listOf("/api/v1/auth/captcha", "/api/v1/auth/login", "/api/v1/chapters/123"), paths)
    }

    @Test fun copyPublicStorySearchThroughReading() = runBlocking {
        val paths = mutableListOf<String>()
        val client = mock { path ->
            paths += path
            200 to when (path) {
                "/api/v3/search/books" -> """{"code":200,"results":{"list":[{"path_word":"river","name":"Original River"}]}}"""
                "/api/v3/book/river" -> """{"code":200,"results":{"book":{"name":"Original River"}}}"""
                "/api/v3/book/river/volumes" -> """{"code":200,"results":{"list":[{"id":"v1","name":"River"}]}}"""
                "/api/v3/book/river/volume/v1" -> """{"code":200,"results":{"volume":{"id":"v1","name":"River","is_lock":false,"txt_addr":"https://content.example/river.txt"}}}"""
                "/river.txt" -> publicText
                else -> error("Unexpected request $path")
            }
        }
        val source = CopyMangaNovelSource(context, client)
        val hit = source.search("Original River").getOrNull()!!.single()
        val detail = source.getDetail(hit.id).getOrNull()!!
        assertEquals("Original River", detail.title)
        val chapter = source.getChapters(detail.id).getOrNull()!!.single()
        assertTrue(source.getChapterText(chapter.id).getOrNull()!!.contains(publicText))
        assertTrue(source.getDownloadInfo(hit.id).getOrNull()!!.url.endsWith("#${CopyMangaNovelSource.EPUB_MARKER}"))
        assertEquals(listOf("/api/v3/search/books", "/api/v3/book/river", "/api/v3/book/river/volumes", "/api/v3/book/river/volume/v1", "/river.txt"), paths)
    }
}
