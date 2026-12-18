package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceResult
import com.example.source.sync.ManagedNativeNovel
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManagedNativeNovelOriginFlowTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val requested = mutableListOf<Request>()

    private fun client(handler: (Request) -> Pair<Int, String>) =
        OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requested += req
            val (status, html) = handler(req)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
                .body(html.toResponseBody("text/html".toMediaType())).apply {
                    if (status == 302) header("Location", "https://third.example.org/secret")
                }.build()
        }.build()

    private fun profile(host: String) = ManagedNativeNovel.decode("sudugu", mapOf(
        "origin" to "https://$host", "searchPath" to "/new-search", "searchParam" to "query",
        "searchCards" to ".new-results li", "searchTitle" to "a[href]",
        "detailTitle" to "#new-book-title", "catalog" to ".new-toc a[href]", "reader" to "#new-body",
    ))

    @Test fun sameInstalledSourceMovesHostWithoutMovingIdsOrChangingHostMidDirectory() {
        runBlocking {
            val first = "first.example.org"
            val second = "second.example.org"
            var active = profile(first)
            val http = client { req ->
                when (req.url.host to req.url.encodedPath) {
                    first to "/new-search" -> 200 to
                        """<base href="https://third.example.org/"><ul class="new-results">
                            <li><a href="/111/">Fixture Book</a></li>
                            <li><a href="https://third.example.org/222/">Wrong Site</a></li>
                            <li><a href="https://www.sudugu.cc/333/">Previous Host</a></li>
                            </ul>"""
                    first to "/111/" -> {
                        if (requested.count { it.url.encodedPath == "/111/" } > 1) active = profile(second)
                        200 to """<h1 id="new-book-title">Fixture Detail</h1><div class="new-toc">
                            <a href="/111/222.html">Chapter One</a>
                            <a href="https://third.example.org/111/225.html">Other Site</a></div>
                            <div id="pages"><a href="/111/2">下一页</a></div>"""
                    }
                    first to "/111/2" -> 200 to """<div class="new-toc"><a href="/111/223.html">Chapter Two</a></div>"""
                    second to "/111/222.html" -> 200 to
                        """<base href="https://third.example.org/">
                           <main id="new-body"><p>Second origin, same saved chapter.</p></main>"""
                    else -> error("Unexpected fixture network target: ${req.url}")
                }
            }
            val source = WebNovelSource(context, WebNovelSite.SUDUGU, client = http,
                managedClientForTest = http, nativeProfile = { active })

            val savedBookId = "/111/"
            val savedChapterId = "/111/222.html"
            val search = source.search("Fixture Book") as SourceResult.Success
            assertEquals(listOf(savedBookId), search.data.map { it.id })
            val searchReq = requested.single()
            assertEquals("POST", searchReq.method)
            val form = searchReq.body as FormBody
            assertEquals("query", form.name(0))
            assertEquals("Fixture Book", form.value(0))
            val detail = source.getDetail(savedBookId) as SourceResult.Success
            assertEquals("Fixture Detail", detail.data.title)
            val download = source.getDownloadInfo(savedBookId) as SourceResult.Success
            val marker = download.data.url.toHttpUrl()
            assertEquals("www.sudugu.cc", marker.host)
            val chapters = source.getChapters(savedBookId) as SourceResult.Success
            assertEquals(listOf(savedChapterId, "/111/223.html"), chapters.data.map { it.id })
            assertEquals(first, requested.last().url.host)
            assertEquals("/111/2", requested.last().url.encodedPath)

            val chapter = source.getChapterText(savedChapterId) as SourceResult.Success
            assertEquals("Second origin, same saved chapter.", chapter.data)
            assertEquals(second, requested.last().url.host)
            assertEquals("https://$second/111/", source.getShareUrl(savedBookId))
            assertEquals(savedBookId, source.bookIdFromDownloadUrl(marker))
            assertTrue(requested.none { it.header("Cookie") != null || it.header("Authorization") != null })
        }
    }

    @Test fun relocatedSourceReturnsDenialInsteadOfFollowingRedirectOrRetryingOriginalHost() {
        runBlocking {
            val http = client { 302 to "<p>fixture</p>" }
            val source = WebNovelSource(context, WebNovelSite.SUDUGU, client = http,
                managedClientForTest = http, nativeProfile = { profile("first.example.org") })
            assertTrue(source.getDetail("/111/") is SourceResult.Error)
            assertEquals(listOf("first.example.org"), requested.map { it.url.host })
        }
    }
}
