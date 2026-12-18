package com.example.source.sync

import android.content.Context
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.source.impl.PublicNovelSite
import com.example.source.impl.PublicNovelSource
import com.example.source.impl.managedNovelSameOriginAsset
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

private const val HOST = "www.quanben.io"
private const val ID = "xiyouji"
private const val WORK = "/n/xiyouji/"
private const val CHAPTER = "/n/xiyouji/1.html"
private const val CATEGORY = "/c/wenxue.html"
private const val FIRST_REVISION = 21
private const val SECOND_REVISION = 22
private const val KEYWORD = "西 游+记&"

private fun <T> SourceResult<T>.expected(): T {
    assertTrue("Public fixture operation failed: " + this, this is SourceResult.Success)
    return (this as SourceResult.Success).data
}

/** App-owned parser/transport shape, deterministic supplied HTML, no upstream requests. */
internal class QuanbenBatchFixture(context: Context) {
    private val http = OkHttpClient.Builder().addInterceptor { chain -> response(chain) }.build()
    val source = PublicNovelSource(context, PublicNovelSite.QUANBEN, client = http)

    suspend fun verifyRevision(revision: Int): Map<String, String> =
        verifyCore(revision) + verifyDiscover(revision)

    suspend fun verifyCore(revision: Int): Map<String, String> {
        val updated = revision == SECOND_REVISION
        val suffix = if (updated) "second" else "first"
        val card = source.search(KEYWORD).expected().single()
        assertEquals("quanben", card.sourceId)
        assertEquals(ID, card.id)
        assertEquals("$suffix search result", card.title)
        val searchCover = assertAsset(card.cover, "/covers/search-$suffix.jpg")
        assertTrue(source.getCoverHeaders(searchCover).isEmpty())
        val detail = source.getDetail(card.id).expected()
        assertEquals(card.id, detail.id)
        assertEquals("$suffix detailed work", detail.title)
        assertEquals("$suffix author", detail.author)
        assertEquals("$suffix synopsis", detail.description)
        assertEquals("https://$HOST$WORK", source.getShareUrl(detail.id))
        assertAsset(detail.cover, "/covers/detail.jpg")
        val toa = source.getChapters(detail.id).expected().single()
        assertEquals("https://$HOST$CHAPTER", toa.id)
        assertEquals("$suffix chapter", toa.title)
        val body = source.getChapterContent(toa.id).expected()
        assertEquals("$suffix owned fixture paragraph.", body.text)
        val block = body.blocks.filter { it.imageUrl != null }.single()
        assertAsset(block.imageUrl, "/covers/inline-$suffix.jpg")
        assertTrue(block.headers.isEmpty())
        assertEquals("$suffix detailed work", source.getDetail(ID).expected().title)
        return mapOf(
            "search" to (card.id + "|" + card.title),
            "detail" to listOf(detail.id, detail.title, detail.author, detail.description).joinToString("|"),
            "catalog" to (toa.id + "|" + toa.title),
            "chapterText" to body.text,
        )
    }

    suspend fun verifyDiscover(revision: Int): Map<String, String> {
        val suffix = if (revision == SECOND_REVISION) "second" else "first"
        val top = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "native")
        val directory = source.discoverCatalog().expected()
        assertEquals(listOf("native"), directory.feeds.map { it.id })
        assertFalse(directory.supports(DiscoverDimension.RANKING, "热门"))
        val category = directory.categories.single()
        assertEquals("https://$HOST$CATEGORY", category.id)
        val recommendations = source.discover(top).expected()
        val card = recommendations.entries.single().book
        assertEquals(ID, card.id)
        assertEquals("$suffix site recommendation", card.title)
        assertAsset(card.cover, "/covers/home-$suffix.jpg")
        assertFalse(recommendations.hasMore)
        // Discover -> real Source.getDetail, preserving the search and reader identity.
        val detail = source.getDetail(card.id).expected()
        assertEquals(card.id, detail.id)
        assertEquals("$suffix detailed work", detail.title)
        assertEquals("$suffix synopsis", detail.description)
        val discoveredChapter = source.getChapters(detail.id).expected().single()
        assertEquals("https://$HOST$CHAPTER", discoveredChapter.id)
        val read = source.getChapterContent(discoveredChapter.id).expected()
        assertEquals("$suffix owned fixture paragraph.", read.text)
        val categoryInput = top.copy(categoryId = category.id)
        val list = source.discover(categoryInput).expected()
        val categoryBook = list.entries.single().book
        assertEquals("$suffix category entry", categoryBook.title)
        assertAsset(categoryBook.cover, "/covers/category-$suffix.jpg")
        assertEquals("https://$HOST$CATEGORY?page=2", list.nextCursor)
        assertTrue(list.hasMore)
        val page = source.discover(categoryInput.copy(page = 2, offset = 1, cursor = list.nextCursor)).expected()
        assertEquals("$suffix category page two", page.entries.single().book.title)
        assertAsset(page.entries.single().book.cover, "/covers/category-two-$suffix.jpg")
        assertFalse(page.hasMore)
        return mapOf(
            "discoverRecommendation" to (card.id + "|" + card.title),
            "discoverCategory" to (category.id + "|" + categoryBook.title),
            "discoverPagination" to (page.entries.single().book.id + "|" + page.entries.single().book.title),
            "discoverDetail" to listOf(detail.id, detail.title, detail.author, detail.description).joinToString("|"),
            "discoverRead" to (discoveredChapter.id + "|" + read.text),
        )
    }

    private fun assertAsset(raw: String?, path: String): String {
        val value = requireNotNull(raw)
        val route = value.toHttpUrl()
        assertTrue(ManagedPublicTransfer.isRoute(route))
        assertEquals("https://$HOST$path", route.queryParameter("target"))
        return value
    }

    private fun response(chain: Interceptor.Chain): Response {
        val r = chain.request()
        assertEquals("GET", r.method)
        assertEquals("https", r.url.scheme)
        assertEquals(HOST, r.url.host)
        assertEquals(443, r.url.port)
        assertNull(r.header("Authorization"))
        assertNull(r.header("Cookie"))
        val html = when (r.url.encodedPath) {
            "/index.php" -> {
                assertEquals("book", r.url.queryParameter("c"))
                assertEquals("search", r.url.queryParameter("a"))
                assertEquals(KEYWORD, r.url.queryParameter("keywords"))
                assertEquals(setOf("c", "a", "keywords"), r.url.queryParameterNames)
                """<base href="https://foreign.example.org/">
                  <div class="list2"><h3><a href="$WORK">first search result</a></h3><img src="/covers/search-first.jpg"></div>
                  <div class="recommendations"><div class="list2"><h3><a href="/n/ignored/">Not a result</a></h3></div></div>"""
            }
            "/search-v2.html" -> {
                assertEquals("book", r.url.queryParameter("c"))
                assertEquals("search", r.url.queryParameter("a"))
                assertEquals(KEYWORD, r.url.queryParameter("q"))
                assertEquals(setOf("c", "a", "q"), r.url.queryParameterNames)
                """<base href="https://foreign.example.org/">
                  <div class="search-results-v2"><h2><a href="$WORK">second search result</a></h2>
                    <img aria-hidden="true" src="/covers/hidden.jpg"><img src="/covers/search-second.jpg"></div>
                  <div class="search-results-v2"><h2><a href="https://foreign.example.org/n/ignored/">Not same origin</a></h2></div>
                  <div class="list2"><h3><a href="/n/ignored/">Stale layout</a></h3></div>"""
            }
            WORK -> """<base href="https://foreign.example.org/"><meta property="og:image" content="/covers/detail.jpg">
              <h1 class="book-title-first">first detailed work</h1><h1 class="book-title-second">second detailed work</h1>
              <p class="book-author-first">first author</p><p class="book-author-second">second author</p>
              <p class="description-first">first synopsis</p><p class="description-second">second synopsis</p>"""
            WORK + "list.html" -> """<div class="list3"><a href="$CHAPTER">first chapter</a></div>
              <div class="chapter-list-v2"><a href="$CHAPTER">second chapter</a>
              <a href="/n/another/1.html">Not same work</a>
              <a href="https://foreign.example.org$CHAPTER">Not same origin</a></div>"""
            CHAPTER -> """<base href="https://foreign.example.org/">
              <article id="content"><p>first owned fixture paragraph.</p><img src="/covers/inline-first.jpg"></article>
              <article id="chapter-content-v2"><p>second owned fixture paragraph.</p>
              <img src="/covers/inline-second.jpg"><img src="https://foreign.example.org/blocked.jpg"></article>"""
            "/" -> nav() + cards("site recommendation", "home", WORK)
            CATEGORY -> if (r.url.queryParameter("page") == "2") cards("category page two", "category-two", "/n/sanguoyanyi/")
                else cards("category entry", "category", WORK) +
                    """<a class="more" href="https://foreign.example.org/next">Foreign</a>
                       <a class="more" href="$CATEGORY?page=2">Next</a>"""
            else -> error("Unexpected anonymous public fixture URL: " + r.url)
        }
        return Response.Builder().request(r).code(200).protocol(Protocol.HTTP_1_1)
            .message("Quanben fixture").body(html.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
    }

    private fun nav() = """<nav><a class="genre" href="$CATEGORY">经典</a></nav>"""

    private fun cards(label: String, image: String, work: String): String = listOf("first","second").joinToString("") {
        """<div class="result-$it"><h3><a href="$work">$it $label</a></h3><img src="/covers/$image-$it.jpg"></div>"""
    }
}

/** Requires the source repo's two compiled Batch A assets, injected as bytes; one installed APK. */
@RunWith(AndroidJUnit4::class)
class QuanbenBatchSnapshotDeviceTest {
    @Test fun quanbenCoreProfileRevisionsInSameApk() = runBlocking {
        exercise(BatchAProof.Surface.CORE) { fixture, r -> fixture.verifyCore(r) }
    }

    @Test fun quanbenDiscoveryProfileRevisionsInSameApk() = runBlocking {
        exercise(BatchAProof.Surface.DISCOVER_MODEL) { fixture, r -> fixture.verifyDiscover(r) }
    }

    @Test fun quanbenManagedMediaRejectsForeignInsecureAndCredentialUrlsWithoutNetwork() {
        val home = ("https://" + HOST + "/").toHttpUrl()
        val page = home.resolve(WORK)!!
        val safe = managedNovelSameOriginAsset(home, page, "/covers/permit.jpg")
        assertEquals("https://$HOST/covers/permit.jpg", safe!!.toHttpUrl().queryParameter("target"))
        for (bad in listOf("http://$HOST/invalid.jpg", "https://foreign.example.org/image.jpg",
            "https://$HOST:8443/invalid.jpg", "https://user:secret@$HOST/invalid.jpg", "//foreign.example.org/invalid.jpg")) {
            assertNull(managedNovelSameOriginAsset(home, page, bad))
        }
    }

    private suspend fun exercise(
        surface: BatchAProof.Surface,
        verify: suspend (QuanbenBatchFixture, Int) -> Map<String, String>,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val previous = ManagedSourceCatalogRegistry.current()
        val path = File(context.noBackupFilesDir, "qa-quanben-batch-a-" + UUID.randomUUID())
        val store = SourceCatalogStore(AndroidSourceCatalogStorage(path),
            SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2),
            preservesIdentities = { old, new -> new.preservesIdsFrom(old) })
        val incoming = AtomicReference<ByteArray>()
        val manager = SourceManager()
        val fixture = QuanbenBatchFixture(context)
        try {
            manager.initialize()
            manager.registerSource(fixture.source)
            val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { requireNotNull(incoming.get()) },
                publish = { snapshot ->
                    manager.installOfficialCatalogSources(snapshot.publicSources)
                    ManagedSourceCatalogRegistry.install(snapshot)
                })
            assertNull(backend.restore())
            val evidence = listOf(FIRST_REVISION, SECOND_REVISION).map { revision ->
                incoming.set(assets.open("catalog-v2-batch-a-revision-$revision.json").use { it.readBytes() })
                val status = requireNotNull(backend.refresh { true })
                assertTrue(status.changed)
                val installed = requireNotNull(store.current())
                assertEquals(revision, installed.revision)
                assertArrayEquals(requireNotNull(incoming.get()), installed.document)
                assertSame(fixture.source, manager.getSource("quanben"))
                installed.document to verify(fixture, revision)
            }
            val before = evidence[0].second
            val after = evidence[1].second
            assertEquals(before.keys, after.keys)
            for (key in before.keys) assertNotEquals(key, before[key], after[key])
            for ((catalog, operations) in evidence) {
                for ((operation, observed) in operations) {
                    BatchAProof.observed("quanben", surface, operation, catalog, observed)
                }
            }
        } finally {
            ManagedSourceCatalogRegistry.install(previous ?: ManagedSourceCatalog(emptyList()))
            AtomicFile(path).delete()
        }
    }
}
