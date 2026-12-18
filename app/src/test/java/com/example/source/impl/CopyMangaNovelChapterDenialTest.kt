package com.example.source.impl

import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CopyMangaNovelChapterDenialTest {
    @Test fun `conflicting book or volume references stop before text request`() = runBlocking {
        for ((book, volume) in listOf("other-book" to "v1", "book" to "other-volume")) {
            val paths = mutableListOf<String>()
            val client = mock(paths) {
                200 to """{"code":200,"results":{"book":{"path_word":"$book"},"volume":{"id":"$volume","txt_addr":"https://content.example/book.txt"}}}"""
            }
            assertTrue(CopyMangaNovelSource(ApplicationProvider.getApplicationContext(), client)
                .getChapterText("book::v1") is SourceResult.Error)
            assertEquals(listOf("/api/v3/book/book/volume/v1"), paths)
        }
    }

    @Test fun `matching or legacy omitted identities still fetch public text`() = runBlocking {
        for ((bookField, volumeField) in listOf("\"book\":{\"path_word\":\"book\"}," to "\"id\":\"v1\"," , "" to "")) {
            val paths = mutableListOf<String>()
            val client = mock(paths) { path ->
                if (path == "/book.txt") 200 to "公开正文。"
                else 200 to """{"code":200,"results":{${bookField}"volume":{${volumeField}"txt_addr":"https://content.example/book.txt"}}}"""
            }
            assertEquals(SourceResult.Success("公开正文。"), CopyMangaNovelSource(ApplicationProvider.getApplicationContext(), client)
                .getChapterText("book::v1"))
            assertEquals(listOf("/api/v3/book/book/volume/v1", "/book.txt"), paths)
        }
    }
    @Test fun `vip volume cannot request its text`() = runBlocking {
        val paths = mutableListOf<String>()
        val client = mock(paths) {
            200 to """{"code":200,"results":{"volume":{"id":"v1","is_vip":true,"txt_addr":"https://content.example/book.txt"}}}"""
        }
        assertTrue(CopyMangaNovelSource(ApplicationProvider.getApplicationContext(), client)
            .getChapterText("book::v1") is SourceResult.Error)
        assertEquals(listOf("/api/v3/book/book/volume/v1"), paths)
    }

    @Test fun `refused text or verification html never becomes chapter content`() = runBlocking {
        for ((status, body) in listOf(403 to "", 200 to "<title>Just a moment</title>")) {
            val paths = mutableListOf<String>()
            val client = mock(paths) { path ->
                if (path == "/book.txt") status to body
                else 200 to """{"code":200,"results":{"volume":{"id":"v1","is_vip":false,"txt_addr":"https://content.example/book.txt"}}}"""
            }
            assertTrue(CopyMangaNovelSource(ApplicationProvider.getApplicationContext(), client)
                .getChapterText("book::v1") is SourceResult.Error)
            assertEquals(listOf("/api/v3/book/book/volume/v1", "/book.txt"), paths)
        }
    }

    private fun mock(paths: MutableList<String>, respond: (String) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            paths += path
            val (status, body) = respond(path)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status)
                .message("fixture").body(body.toResponseBody()).build()
        }.build()
}
