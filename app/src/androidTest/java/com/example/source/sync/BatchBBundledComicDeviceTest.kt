package com.example.source.sync

import android.app.Application
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverPage
import com.example.discover.DiscoverQuery
import com.example.source.SourceResult
import com.example.source.js.JsComicSource
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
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

/** Same installed APK, compiled snapshots, real durable store and QuickJS. Test-only synthetic network. */
@RunWith(AndroidJUnit4::class)
class BatchBBundledComicDeviceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val assets get() = InstrumentationRegistry.getInstrumentation().context.assets
    private val pufei = "https://www.pufeimh.com/comic/batch-b"
    private val nineteen = "https://m.sxchex.com/comic/42"

    private suspend fun verifyRevisions(
        key: String,
        surface: BatchBProof.Surface,
        test: suspend (JsComicSource, Boolean, (String, String) -> Unit) -> Unit,
    ) {
        val originals = ManagedSourceCatalogRegistry.current()
        val file = File(app.noBackupFilesDir, "batch-b-comic-" + UUID.randomUUID())
        val store = SourceCatalogStore(AndroidSourceCatalogStorage(file),
            SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2),
            preservesIdentities = { old, new -> new.preservesIdsFrom(old) })
        val incoming = AtomicReference(ByteArray(0))
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { incoming.get() })
        val adapter = app.assets.open("js_extra/$key.js").bufferedReader().use { it.readText() }
        val fixture = assets.open("comic-batch-b/response-fixtures.js").bufferedReader().use { it.readText() }
        val httpFixture = "Network.get = async (url, headers) => batchBReply('$key', url, headers);"
        val pufeiFixture = if (key == "pufei") """
            Pufei.prototype.request = async function(url, headers) {
                const reply = batchBReply('pufei', url, headers);
                this.checkAccess(reply);
                return reply;
            };
            Convert.decryptAesCbc = () => Convert.encodeUtf8(JSON.stringify(batchBPufeiPublicArray()));
        """.trimIndent() else ""
        val script = listOf(adapter, fixture, httpFixture, pufeiFixture).joinToString("\n")
        // Test-only reply seam; application scripts and the default bridge are unchanged.
        val source = JsComicSource(app, key, "Batch B " + key, "fixture", script, loginRequired = false,
            apkOwnsManagedProfile = true)
        try {
            for (revision in listOf(31, 32)) {
                val snapshot = assets.open("catalog-v2-batch-b-revision-$revision.json").use { it.readBytes() }
                incoming.set(snapshot)
                assertTrue(requireNotNull(backend.refresh { true }).changed)
                val installed = requireNotNull(store.current())
                assertEquals(revision, installed.revision)
                assertArrayEquals(snapshot, installed.document)
                assertEquals("js_$key", source.id)
                val answers = linkedMapOf<String, String>()
                test(source, revision == 32) { operation, actual ->
                    assertTrue(actual.isNotBlank()); assertNull(answers.put(operation, actual))
                }
                answers.forEach { (op, actual) -> BatchBProof.observed(source.id, surface, op, installed.document, actual) }
                assertFalse(requireNotNull(backend.refresh { true }).changed)
            }
        } finally {
            if (originals != null) ManagedSourceCatalogRegistry.install(originals)
            else {
                val ref = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active")
                ref.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                (ref.get(ManagedSourceCatalogRegistry) as MutableStateFlow<ManagedSourceCatalog?>).value = null
            }
            AtomicFile(file).delete()
        }
    }

    @Test fun pufeiCore() = runBlocking {
        verifyRevisions("pufei", BatchBProof.Surface.CORE) { source, beta, record ->
            val label = if (beta) "Beta" else "Alpha"
            val book = source.search("Fixture").ok().single()
            assertEquals(pufei, book.id); assertEquals("Fixture $label", book.title)
            record("search", book.id + "|" + book.title)
            val detail = source.getDetail(book.id).ok()
            assertEquals(book.id, detail.id); assertEquals("$label Artist", detail.author); assertEquals("$label synopsis", detail.description)
            record("detail", detail.author + "|" + detail.description)
            val stable = pufei + "\u0001https://www.pufeimh.com/chapter/42-7.html"
            val next = stable.replace("42-7", if (beta) "42-9" else "42-6")
            val ch = source.getChapters(book.id).ok().map { it.id }
            assertEquals(setOf(stable, next), ch.toSet()); assertEquals(2, ch.size)
            record("catalog", ch.joinToString("|"))
            val pages = source.getChapterImages(stable).ok()
            assertEquals(pagesFor("pufei", beta), pages)
            assertTrue(source.getChapterImages(stable.replace("42-7", "42-8")) is SourceResult.Error)
            record("chapterPages", decodeOwnedRasters(pages))
        }
    }

    @Test fun pufeiDiscoverModel() = runBlocking {
        verifyRevisions("pufei", BatchBProof.Surface.DISCOVER_MODEL) { source, beta, record ->
            val label = if (beta) "Beta" else "Alpha"
            val catalog = source.discoverCatalog(true).ok()
            val facet = catalog.categories.single { it.label == if (beta) "New genre" else "Old genre" }
            val q = DiscoverQuery(DiscoverDimension.CLICKS, "总", feedId = "explore:0")
            val cat = source.discover(q.copy(feedId = null, categoryId = facet.id)).ok().firstBook()
            assertEquals(pufei, cat.id); assertEquals("$label-p1-tag" + (if (beta) 21 else 11), cat.title)
            record("discoverCategory", facet.id + "|" + cat.title)
            val rank = source.discover(q).ok()
            val rankWork = rank.firstBook()
            assertEquals(pufei, rankWork.id); assertEquals("$label-p1", rankWork.title)
            assertEquals(if (beta) 2 else 1, rank.entries.size)
            record("discoverRanking", rankWork.title)
            assertTrue(rank.hasMore)
            val nextPage = source.discover(q.copy(page = 2)).ok()
            val selected = nextPage.firstBook()
            assertEquals("$label-p2", selected.title)
            assertEquals(pufei, selected.id)
            record("discoverPagination", rank.entries.size.toString() + "|" + selected.title)
            val detail = source.getDiscoverMetadata(selected.id).ok()
            assertEquals("$label synopsis", detail.description)
            record("discoverDetail", detail.id + "|" + detail.description)
            val chapter = source.getChapters(detail.id).ok().single { it.title == "Stable" }
            val pages = source.getChapterImages(chapter.id).ok()
            assertEquals(pagesFor("pufei", beta), pages)
            record("discoverRead", chapter.id + "|" + decodeOwnedRasters(pages))
        }
    }

    @Test fun nineteenCore() = runBlocking {
        verifyRevisions("nineteen", BatchBProof.Surface.CORE) { source, beta, record ->
            val label = if (beta) "Beta" else "Alpha"
            val book = source.search("Fixture").ok().single()
            assertEquals(nineteen, book.id); assertEquals("Search $label", book.title)
            record("search", book.id + "|" + book.title)
            val detail = source.getDetail(book.id).ok()
            assertEquals("$label Artist", detail.author); assertEquals("$label synopsis", detail.description)
            val tags = detail.comicInfo?.tags.orEmpty()
            assertTrue(tags.any { it.endsWith("$label topic") }); assertFalse(tags.any { it.contains("Outside topic") })
            record("detail", detail.author + "|" + detail.description + "|" + tags.joinToString("|"))
            val stable = nineteen + "\u0001/chapter/7"
            val next = stable.replace("/7", if (beta) "/9" else "/6")
            val ch = source.getChapters(book.id).ok().map { it.id }
            assertEquals(setOf(stable, next), ch.toSet()); assertEquals(2, ch.size)
            record("catalog", ch.joinToString("|"))
            val pages = source.getChapterImages(stable).ok()
            assertEquals(pagesFor("nineteen", beta), pages)
            assertTrue(source.getChapterImages(stable.replace("/7", "/8")) is SourceResult.Error)
            record("chapterPages", decodeOwnedRasters(pages))
        }
    }

    @Test fun nineteenDiscoverModel() = runBlocking {
        verifyRevisions("nineteen", BatchBProof.Surface.DISCOVER_MODEL) { source, beta, record ->
            val page = if (beta) 2 else 1
            val label = if (beta) "Beta" else "Alpha"
            val catalog = source.discoverCatalog(true).ok()
            val region = catalog.categories.single { it.label == if (beta) "New region" else "Old region" }
            val topic = catalog.categories.single { it.label == if (beta) "New topic" else "Old topic" }
            val update = DiscoverQuery(DiscoverDimension.UPDATES, "最新", feedId = "explore:0")
            val regionResult = source.discover(update.copy(feedId = null, page = page, categoryId = region.id)).ok().firstBook()
            val topicResult = source.discover(update.copy(feedId = null, page = page, categoryId = topic.id)).ok().firstBook()
            assertTrue(regionResult.title.contains(if (beta) "/city/21" else "/city/11"))
            assertTrue(topicResult.title.contains(if (beta) "/tags/25" else "/tags/15"))
            record("discoverCategory", regionResult.title + "|" + topicResult.title)
            val news = source.discover(update.copy(page = page)).ok().firstBook()
            assertEquals("$label /custom/update p$page", news.title)
            record("discoverUpdates", news.title)
            val rank = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "explore:1")
            val firstRank = source.discover(rank).ok()
            assertEquals(beta, firstRank.hasMore)
            val hot = source.discover(rank.copy(page = page)).ok().firstBook()
            val finished = source.discover(rank.copy(range = "完结", feedId = "explore:2", page = page)).ok().firstBook()
            assertEquals("$label /category/order/hits p$page", hot.title)
            assertEquals("$label /category/finish/2/order/hits p$page", finished.title)
            record("discoverRanking", hot.title + "|" + finished.title)
            record("discoverPagination", firstRank.hasMore.toString() + "|" + hot.title)
            assertEquals(nineteen, hot.id)
            val detail = source.getDiscoverMetadata(hot.id).ok()
            assertEquals("$label synopsis", detail.description)
            record("discoverDetail", detail.id + "|" + detail.description)
            val chapter = source.getChapters(hot.id).ok().single { it.title == "Stable" }
            val pages = source.getChapterImages(chapter.id).ok()
            assertEquals(pagesFor("nineteen", beta), pages)
            record("discoverRead", chapter.id + "|" + decodeOwnedRasters(pages))
        }
    }

    /** Run the existing guarded image route against generated raster bytes, never actual upstream media. */
    private fun decodeOwnedRasters(pages: List<String>): String {
        val colors = mapOf("alpha.png" to Color.rgb(200, 20, 30), "beta.png" to Color.rgb(40, 180, 60),
            "a.webp" to Color.rgb(20, 90, 210), "b.webp" to Color.rgb(225, 130, 15))
        val testSecure = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertNull(request.header("Authorization")); assertNull(request.header("Cookie"))
            val endpoint = request.url
            val name = endpoint.pathSegments.last()
            assertTrue(endpoint.isHttps)
            assertTrue(endpoint.host in setOf("m.sxchex.com", "www.pufeimh.com"))
            assertEquals("/qa/" + name, endpoint.encodedPath)
            assertTrue(name in colors)
            val mime = (if (name.endsWith(".png")) "image/png" else "image/webp").toMediaType()
            val bytes = assets.open("comic-batch-a/$name").use { it.readBytes() }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("Synthetic raster").body(bytes.toResponseBody(mime)).build()
        }.build()
        val client = OkHttpClient.Builder().addInterceptor(ManagedPublicTransfer.imageInterceptor { testSecure }).build()
        return pages.joinToString("|") { token ->
            assertTrue(ManagedBundleMedia.token(token))
            val request = Request.Builder().url(token).build()
            client.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
                val body = requireNotNull(response.body)
                val bytes = body.bytes()
                val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                try {
                    assertEquals(2, bitmap.width); assertEquals(2, bitmap.height)
                    val name = requireNotNull(request.url.queryParameter("target")).substringAfterLast('/')
                    val pixel = bitmap.getPixel(1, 1)
                    assertEquals(colors.getValue(name), pixel)
                    token + "|" + pixel
                } finally { bitmap.recycle() }
            }
        }
    }


    private fun pagesFor(key: String, beta: Boolean): List<String> {
        val host = if (key == "pufei") "www.pufeimh.com" else "m.sxchex.com"
        val image = if (beta) "beta.png" else "alpha.png"
        return listOf(requireNotNull(ManagedBundleMedia.image(key, "https://$host/qa/$image")))
    }
    private fun DiscoverPage.firstBook() = entries.first().book.also { assertTrue(supported) }
    private fun <T> SourceResult<T>.ok(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw AssertionError(exception.message, exception)
    }
}
