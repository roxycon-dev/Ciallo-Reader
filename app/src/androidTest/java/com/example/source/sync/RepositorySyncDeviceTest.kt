package com.example.source.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.source.ComicSource
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.source.impl.WebNovelSite
import com.example.source.impl.WebNovelSource
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositorySyncDeviceTest {
    private fun <T> SourceResult<T>.value(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw AssertionError(exception.toString())
    }

    @Test fun publishedCatalog() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveCatalog") == "true")
        val download = GitHubSourceCatalogFetcher(runtime = true).fetch()
        val release = ManagedSourceCatalogDecoder.stableVerifier().verify(download)
        assertTrue(release.sources.sources.size >= 38)
        assertTrue(release.revision > 0)
        android.util.Log.i("CatalogProbe", "revision=${release.revision} digest=${release.payloadSha256Hex}")
    }

    @Test fun nativeDirectoryAndJsonMapping() = runBlocking {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("catalog-v5.json").use { it.readBytes() }
        val transport = ManagedPublicDocumentTransport { url ->
            val n = url.encodedPath.substringAfterLast('/').substringBefore('.').toInt()
            Jsoup.parse("""<div class="item"><h3><a href="/123/">Book $n</a></h3></div>
                <a class="gr" href="/top/lastupdate/${n+1}.html">Next</a>""", url.toString())
        }
        val catalog = ManagedSourceCatalogDecoder.stableVerifier(transport).verify(bytes).sources
        val directory = requireNotNull(catalog.discoveryFor("sudugu"))
        assertEquals(7, directory.discoverCatalog().value().categories.size)
        val query = DiscoverQuery(DiscoverDimension.UPDATES, "最新")
        assertTrue(directory.discover(query).value().hasMore)
        val hit = directory.discover(query.copy(page = 2)).value().entries.single().book
        assertEquals("Book 2", hit.title)
        assertEquals("/123/", hit.id)
        assertEquals("sudugu", hit.sourceId)
        val json = ManagedJsonList.decode(mapOf("use" to "both", "rows" to "result.items", "title" to "name",
            "path" to "/books/{id}/", "id" to "code", "next" to "next"))
        val doc = json.parse("""{"result":{"items":[{"name":"<b>Book</b>","code":42}]},"next":"/feed?page=2"}""",
            requireNotNull(catalog.sources.single { it.id == "repo_peppercarrot" }.publicAdapter).origin)
        assertEquals("/books/42/", doc.selectFirst(".entry a")!!.attr("href"))
        assertEquals("<b>Book</b>", doc.selectFirst(".entry a")!!.text())
        assertEquals("/feed?page=2", doc.selectFirst(".next")!!.attr("href"))
    }

    @Test fun installDiscoverRepairAndRestore() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val initial = instrumentation.context.assets.open("catalog-v5.json").use { it.readBytes() }
        val file = File(context.cacheDir, "test-rules-" + System.nanoTime())
        val manager = SourceManager()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).code(200).message("ok").protocol(Protocol.HTTP_1_1)
                .body("""<div id="txt"><p>Original chapter body.</p></div>
                    <div id="changed"><p>Corrected chapter body.</p></div>""".toResponseBody("text/html; charset=utf-8".toMediaType())).build()
        }.build()
        val old = WebNovelSource(context, WebNovelSite.DINGDIAN888, managedClientForTest = http)
        manager.registerSource(old)
        val transport = ManagedPublicDocumentTransport { url ->
            val html = when (url.encodedPath) {
                "/search" -> {
                    assertEquals("item", url.queryParameter("q"))
                    """<div class="card"><a href="/work">Found</a></div>"""
                }
                "/rank" -> {
                    assertEquals("hot", url.queryParameter("sort"))
                    val page = url.queryParameter("page")
                    """<div class="card"><a href="/work">Page $page</a></div>
                       <a class="next" href="/rank?sort=hot&amp;page=2">Next</a>"""
                }
                "/work" -> """<h1>Detail</h1><li class="chapter"><a href="/read">One</a></li>"""
                "/read" -> """<div class="text">Shared text</div>"""
                else -> error("Unexpected URL $url")
            }
            Jsoup.parse(html, url.toString())
        }
        val verifier = ManagedSourceCatalogDecoder.stableVerifier(transport)
        val store = SourceCatalogStore(AndroidSourceCatalogStorage(file), verifier,
            preservesIdentities = { a,b -> b.preservesIdsFrom(a) })
        var bytes = initial
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { bytes }) { catalog ->
            ManagedSourceCatalogRegistry.install(catalog)
            manager.installOfficialCatalogSources(catalog.publicSources, catalog.comickReplacement, catalog.pausedSourceIds)
        }
        val doc = JSONObject(initial.decodeToString())
        val rows = doc.getJSONArray("sources")
        val rule = (0 until rows.length()).map(rows::getJSONObject).single { it.getString("id") == old.id }
            .getJSONObject("nativeNovel")
        val baseRevision = doc.getInt("revision")
        suspend fun sync(step: Int) {
            val revision = baseRevision + step
            bytes = doc.put("revision", revision).toString().toByteArray()
            assertEquals(revision, backend.refresh { true }!!.installed.revision)
        }
        val original = ManagedSourceCatalogRegistry.current()
        try {
            assertEquals(39, verifier.verify(initial).sources.sources.size)
            backend.refresh { true }
            val id = "repo_example"
            assertNull(manager.getSource(id))
            val row = JSONObject("""{"id":"repo_example","title":"Example","kind":"novel","publicAdapter":{
                "origin":"https://books.example.org",
                "search":{"path":"/search","query":"q","rows":"div.card","link":"a[href]","title":"a"},
                "detail":{"title":"h1"},"catalog":{"rows":"li.chapter","link":"a[href]","title":"a"},
                "reader":{"content":"div.text"}}}""")
            rows.put(row)
            sync(2)
            assertEquals("Found", manager.getSource(id)!!.search("item").value().single().title)
            row.getJSONObject("publicAdapter").put("discover", JSONArray("""[{"id":"top","label":"Top",
                "path":"/rank","kind":"ranking","range":"热门","sortQuery":"sort","sortValue":"hot",
                "pagination":{"query":"page","next":"a.next[href]","maxPages":2}}]"""))
            sync(3)
            val added = manager.getSource(id) as ComicSource
            val query = DiscoverQuery(DiscoverDimension.RANKING, "热门")
            val first = added.discover(query).value()
            assertTrue(first.hasMore)
            assertEquals("Page 1", first.entries.single().book.title)
            val second = added.discover(query.copy(page = 2)).value()
            assertFalse(second.hasMore)
            val work = second.entries.single().book
            assertEquals("Page 2", work.title)
            assertEquals("Detail", added.getDetail(work.id).value().title)
            assertEquals("Shared text", added.getChapterText(added.getChapters(work.id).value().single().id).value())
            val chapter = "/zhangjie/100/201.html"
            assertTrue(old.getChapterText(chapter).value().contains("Original"))
            rule.put("reader", "#changed")
            sync(4)
            assertTrue(old.getChapterText(chapter).value().contains("Corrected"))
            rule.put("reader", "script")
            assertTrue(runCatching { sync(5) }.exceptionOrNull() is SourceCatalogSyncException)
            assertEquals(baseRevision + 4, store.current()!!.revision)
            assertTrue(old.getChapterText(chapter).value().contains("Corrected"))
            rule.put("reader", "#txt")
            row.remove("publicAdapter")
            row.put("availability","paused")
            sync(6)
            assertTrue(manager.availableSources.value.none { it.id == id })
            assertTrue(old.getChapterText(chapter).value().contains("Original"))
            assertEquals(baseRevision + 6, SourceCatalogStore(AndroidSourceCatalogStorage(file), verifier).current()!!.revision)
        } finally {
            ManagedSourceCatalogRegistry.install(original ?: ManagedSourceCatalog(emptyList()))
            file.delete()
        }
    }
}
