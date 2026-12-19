package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.ManagedSourceEntry
import com.example.source.zlibrary.ZLibraryManagedMetadata
import kotlinx.coroutines.runBlocking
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
class ManagedPublicSearchRecoveryTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun sfPublicSearchReadsTheVerifiedResultsTableInsideTheForm() = runBlocking {
        val http = stub { req ->
            assertEquals("s.sfacg.com", req.url.host)
            assertEquals("love", req.url.queryParameter("Key"))
            reply(req, """
                <form id="form1" method="post">
                  <table class="comic_cover"><tr><td></td></tr></table>
                  <table class="comic_cover space10px"><tr><td>
                    <a href="https://book.sfacg.com/Novel/101">Public match</a>
                    <div hidden><a href="https://book.sfacg.com/Novel/102">Hidden</a></div>
                  </td></tr></table>
                  <a href="https://book.sfacg.com/Novel/103">Outside the results table</a>
                </form>
            """.trimIndent())
        }
        withCatalog("sfacg", mapOf("searchParam" to "Key")) {
            val data = (PublicNovelSource(context, PublicNovelSite.SFACG, client = http).search("love") as SourceResult.Success).data
            assertEquals(listOf("101"), data.map { it.id })
        }
    }

    @Test fun suduguDistinguishesTheEmptyOriginalResultsPageFromAnUnexpectedResponse() = runBlocking {
        val http = stub { req ->
            assertEquals("POST", req.method)
            assertEquals("/modules/article/search.php", req.url.encodedPath)
            reply(req, "<div id='fengtui'><h2>与“love”有关的小说</h2></div>")
        }
        withCatalog("sudugu", mapOf("searchParam" to "searchkey", "searchPath" to "/modules/article/search.php")) {
            val source = WebNovelSource(context, WebNovelSite.SUDUGU, client = http)
            assertTrue((source.search("love") as SourceResult.Success).data.isEmpty())
            assertTrue(source.search("missing") is SourceResult.Error)
        }
    }

    @Test fun ixdzs403ReturnsTheOriginalPublicBrowserDestination() = runBlocking {
        val http = stub { req ->
            assertEquals("ixdzs8.com", req.url.host)
            assertNull(req.header("Cookie"))
            reply(req, "<h1>Forbidden</h1>", 403)
        }
        withCatalog("ixdzs8", mapOf("searchParam" to "q")) {
            val source = IxdzsSource(context, client = http)
            val error = (source.search("love & peace") as SourceResult.Error).exception as SourceException.NetworkError
            assertEquals("https://ixdzs8.com/bsearch?q=love%20%26%20peace", error.websiteAction?.officialHttpsUrl)
        }
    }

    @Test fun ixdzsManagedSearchAndChaptersUseReaderUserAgentWithoutCookies() = runBlocking {
        val seenAgents = mutableListOf<String>()
        val http = stub { req ->
            val ua = req.header("User-Agent").orEmpty()
            seenAgents += ua
            assertNull(req.header("Cookie"))
            if (ua.contains("Chrome", ignoreCase = true) || ua.contains("Mozilla", ignoreCase = true)) {
                return@stub reply(req, "<h1>Forbidden</h1>", 403)
            }
            when (req.url.encodedPath) {
                "/bsearch" -> reply(req, """
                    <div class="l-info"><h3 class="bname"><a href="/read/495265/">Sample Book</a></h3></div>
                """.trimIndent())
                "/novel/clist/" -> Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"rs":200,"data":[{"ctype":"0","ordernum":"1","title":"Chapter 1"}]}"""
                        .toResponseBody("application/json; charset=utf-8".toMediaType())).build()
                else -> reply(req, "not found", 404)
            }
        }
        val fields = mapOf(
            "searchParam" to "q",
            "searchCards" to ".l-info",
            "searchTitle" to "h3.bname a[href]",
            "catalogListKey" to "data",
            "chapterTitleKey" to "title",
        )
        withCatalog("ixdzs8", fields) {
            val source = IxdzsSource(context, client = http)
            val books = (source.search("sample") as SourceResult.Success).data
            assertEquals(listOf("495265"), books.map { it.id })
            val chapters = source.chapters("495265")
            assertEquals(listOf("495265/p1"), chapters.map { it.id })
            assertEquals(listOf("EASYREADER/1.6 (+Android Reader)", "EASYREADER/1.6 (+Android Reader)"), seenAgents)
        }
    }

    @Test fun zLibraryUsesTheSelectedNodeAndNeverRetriesAVerificationResponseOnAnotherHost() = runBlocking {
        val calls = mutableListOf<Request>()
        val http = stub { req ->
            calls += req
            assertNull(req.header("Cookie"))
            assertNull(req.header("Authorization"))
            if (req.url.pathSegments.last() == "blocked") reply(req, "<h1>Access denied</h1>", 517)
            else reply(req, """
                <z-bookcard href="/book/111/ab12cd/fixture">
                    <span slot="title">Public metadata</span>
                </z-bookcard>
                <z-bookcard href="https://outside.example.org/book/112/ab13cd/elsewhere">
                    <span slot="title">Wrong site</span>
                </z-bookcard>
            """.trimIndent())
        }
        var node = "z-lib.fm"
        val metadata = ZLibraryManagedMetadata({ node }, http)
        val rules = ManagedNativeNovel.decode("zlibrary", mapOf("searchCards" to ".default-node-only"))
        val data = (metadata.search("love", rules) as SourceResult.Success).data
        assertEquals(listOf("book/111/ab12cd/fixture"), data.map { it.id })
        assertEquals("z-lib.fm", calls.single().url.host)
        val error = (metadata.search("blocked", rules) as SourceResult.Error).exception as SourceException.NetworkError
        assertEquals("https://z-lib.fm/s/blocked", error.websiteAction?.officialHttpsUrl)
        assertEquals(2, calls.size)
        node = "outside.example.org"
        assertTrue(metadata.search("love", rules) is SourceResult.Error)
        assertEquals(2, calls.size)
    }

    @Test fun zLibraryPublicSearchReturnsWebsiteActionFor503And513() = runBlocking {
        for (code in listOf(503, 513)) {
            val http = stub { req -> reply(req, "<html>Checking your browser</html>", code) }
            val metadata = ZLibraryManagedMetadata({ "z-lib.sk" }, http)
            val rules = ManagedNativeNovel.decode("zlibrary", mapOf("detailTitle" to "h1.book-title"))
            val result = metadata.search("love", rules) as SourceResult.Error
            val error = result.exception as SourceException.NetworkError
            assertEquals("HTTP $code should provide official browser action",
                "https://z-lib.sk/s/love", error.websiteAction?.officialHttpsUrl)
        }
    }

    private suspend fun withCatalog(sourceId: String, fields: Map<String, String>, block: suspend () -> Unit) {
        val previous = ManagedSourceCatalogRegistry.current()
        val rule = ManagedNativeNovel.decode(sourceId, fields)
        ManagedSourceCatalogRegistry.install(ManagedSourceCatalog(listOf(
            ManagedSourceEntry(sourceId, "novel", sourceId, null, null, nativeNovel = rule, scoped = true)
        )))
        try {
            block()
        } finally {
            ManagedSourceCatalogRegistry.install(previous ?: ManagedSourceCatalog(emptyList()))
        }
    }

    private fun stub(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { handler(it.request()) }.build()

    private fun reply(request: Request, html: String, code: Int = 200): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("search fixture")
            .body(html.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
}
