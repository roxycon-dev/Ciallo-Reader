package com.example.source.sync

import android.app.Application
import android.os.Build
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
import com.example.source.LoginCredential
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
class BatchCBundledComicDeviceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val assets get() = InstrumentationRegistry.getInstrumentation().context.assets
    private val bili = "https://www.bilimanga.net/detail/42.html"
    private val vomic = "42"

    private suspend fun verifyRevisions(
        key: String,
        surface: BatchCProof.Surface,
        test: suspend (JsComicSource, Boolean, (String, String) -> Unit) -> Unit,
    ) {
        require(Build.PRODUCT.startsWith("sdk_gphone") || Build.HARDWARE in setOf("ranchu","goldfish"))
        val originals = ManagedSourceCatalogRegistry.current()
        val loginPrefs = app.getSharedPreferences("js_source_data", 0)
        val previousLogin = loginPrefs.contains("logged_vomic").let { if (it) loginPrefs.getBoolean("logged_vomic", false) else null }
        val nonce = UUID.randomUUID().toString()

        val file = File(app.noBackupFilesDir, "batch-c-comic-" + UUID.randomUUID())
        val store = SourceCatalogStore(AndroidSourceCatalogStorage(file),
            SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2),
            preservesIdentities = { old, new -> new.preservesIdsFrom(old) })
        val incoming = AtomicReference(ByteArray(0))
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { incoming.get() })
        val adapter = app.assets.open("js_extra/$key.js").bufferedReader().use { it.readText() }
        val fixture = assets.open("comic-batch-c/response-fixtures.js").bufferedReader().use { it.readText() }
        val localAuth = if (key == "vomic") """
            const temporaryFixtureState = new Map();
            let temporaryGrant = null;
            VomicSource.prototype.loadData = key => temporaryFixtureState.get(key);
            VomicSource.prototype.saveData = (key,value) => { temporaryFixtureState.set(key,value); };
            VomicSource.prototype.deleteData = key => { temporaryFixtureState.delete(key); temporaryGrant = null; };
            Network.setCookies = async () => null;
            Network.post = async (url,headers,body) => {
                if (url !== 'https://api.vomicmh.com/pics/login' || !body ||
                    !String(body.email).endsWith('.invalid') || !body.password) throw Error('Unexpected test login');
                temporaryGrant = "$nonce";
                return {status:200,url,body:JSON.stringify({code:200,token:temporaryGrant})};
            };
            Network.get = async (url,headers) => batchCReply('vomic',url,headers,temporaryGrant !== null);
        """.trimIndent() else "Network.get = async (url, headers) => batchCReply('bilimanga', url, headers, false);"
        val script = listOf(adapter, fixture, localAuth).joinToString("\n")
        val source = JsComicSource(app, key, "Batch C " + key, "fixture", script, loginRequired = key == "vomic",
            apkOwnsManagedProfile = true)
        try {
            for (revision in listOf(41, 42)) {
                val snapshot = assets.open("catalog-v2-batch-c-revision-$revision.json").use { it.readBytes() }
                incoming.set(snapshot)
                assertTrue(requireNotNull(backend.refresh { true }).changed)
                val installed = requireNotNull(store.current())
                assertEquals(revision, installed.revision)
                assertArrayEquals(snapshot, installed.document)
                assertEquals("js_$key", source.id)
                val answers = linkedMapOf<String, String>()
                test(source, revision == 42) { operation, actual ->
                    assertTrue(actual.isNotBlank()); assertNull(answers.put(operation, actual))
                }
                answers.forEach { (op, actual) -> BatchCProof.observed(source.id, surface, op, installed.document, actual) }
                assertFalse(requireNotNull(backend.refresh { true }).changed)
            }
        } finally {
            if (key == "vomic") {
                source.logout()
                val edit = loginPrefs.edit()
                if (previousLogin == null) edit.remove("logged_vomic") else edit.putBoolean("logged_vomic", previousLogin)
                check(edit.commit())
            }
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

    @Test fun biliMangaCore() = runBlocking {
        verifyRevisions("bilimanga", BatchCProof.Surface.CORE) { source, beta, record ->
            val label = if (beta) "Beta" else "Alpha"
            val result = source.search("Fixture").ok().single()
            assertEquals(bili, result.id); assertEquals("$label search", result.title)
            assertTrue(source.search("Denied") is SourceResult.Error)
            record("search", result.id + "|" + result.title)
            val detail = source.getDetail(result.id).ok()
            assertEquals("$label Artist", detail.author); assertEquals("$label synopsis", detail.description)
            record("detail", detail.author + "|" + detail.description)
            val stable = bili + "\u0001https://www.bilimanga.net/read/42/8.html"
            val next = stable.replace("/8.html", if (beta) "/9.html" else "/6.html")
            val chapters = source.getChapters(bili).ok().map { it.id }
            assertEquals(setOf(stable, next), chapters.toSet()); assertEquals(2, chapters.size)
            record("catalog", chapters.joinToString("|"))
            val pages = source.getChapterImages(stable).ok()
            assertEquals(expectedBili(beta), pages)
            assertTrue(source.getChapterImages(stable.replace("/8.html", "/77.html")) is SourceResult.Error)
            record("chapterPages", decodeOwnedRasters(pages, "bilimanga"))
        }
    }

    @Test fun biliMangaDiscoverModel() = runBlocking {
        verifyRevisions("bilimanga", BatchCProof.Surface.DISCOVER_MODEL) { source, beta, record ->
            val label = if (beta) "Beta" else "Alpha"
            val page = if (beta) 2 else 1
            val catalog = source.discoverCatalog(true).ok()
            val facet = catalog.categories.single { it.label == "奇幻冒險" }
            val charts = DiscoverQuery(DiscoverDimension.CLICKS, "周", feedId = "explore:1")
            val first = source.discover(charts).ok()
            assertEquals(beta, first.hasMore)
            val rank = source.discover(charts.copy(page = page)).ok().firstBook()
            assertEquals(bili, rank.id); assertEquals("$label /top/weekvisit/p$page", rank.title)
            record("discoverRanking", rank.title)
            record("discoverPagination", first.hasMore.toString() + "|" + rank.title)
            val facetWork = source.discover(charts.copy(feedId = null, categoryId = facet.id, page = page)).ok().firstBook()
            assertEquals("$label /filter/FantasyAdventure/p$page", facetWork.title)
            record("discoverCategory", facet.id + "|" + facetWork.title)
            val latest = source.discover(DiscoverQuery(DiscoverDimension.UPDATES, "最新", page = page, feedId = "explore:0")).ok().firstBook()
            assertEquals("$label /top/lastupdate/p$page", latest.title)
            record("discoverUpdates", latest.title)
            val detail = source.getDiscoverMetadata(rank.id).ok()
            assertEquals("$label synopsis", detail.description)
            record("discoverDetail", detail.id + "|" + detail.description)
            val ch = source.getChapters(detail.id).ok().single { it.title == "Stable" }
            val pages = source.getChapterImages(ch.id).ok()
            assertEquals(expectedBili(beta), pages)
            record("discoverRead", ch.id + "|" + decodeOwnedRasters(pages, "bilimanga"))
        }
    }

    private suspend fun enterSyntheticSession(source: JsComicSource) {
        val email = UUID.randomUUID().toString() + "@batch-c.invalid"
        assertTrue(source.login(LoginCredential(email, UUID.randomUUID().toString())).ok())
    }

    private suspend fun vomicRaster(source: JsComicSource, chapter: String, beta: Boolean): String {
        val pages = source.getChapterImages(chapter).ok()
        val file = if (beta) "beta.png" else "alpha.png"
        assertEquals(listOf("https://www.vomicmh.com/qa/$file"), pages)
        val headers = source.getChapterImageHeaders(chapter, pages)
        assertTrue(headers.values.none { values -> values.keys.any { it.equals("Authorization", true) || it.equals("Cookie", true) } })
        return decodeOwnedRasters(pages, "vomic")
    }

    @Test fun vomicCore() = runBlocking {
        verifyRevisions("vomic", BatchCProof.Surface.CORE) { source, beta, record ->
            source.logout()
            val label = if (beta) "Beta" else "Alpha"
            val entry = source.search("Fixture").ok().single()
            assertEquals(vomic, entry.id); assertEquals("$label search", entry.title)
            record("search", entry.id + "|" + entry.title)
            val meta = source.getDiscoverMetadata(entry.id).ok()
            assertEquals("$label Artist", meta.author); assertEquals("$label synopsis", meta.description)
            record("detail", meta.author + "|" + meta.description)
            val stable = vomic + "\u000142|7|1"
            assertTrue(source.getChapterImages(stable) is SourceResult.Error)
            enterSyntheticSession(source)
            val next = vomic + (if (beta) "\u000142|9|1" else "\u000142|6|1")
            val chapters = source.getChapters(entry.id).ok().map { it.id }
            assertEquals(setOf(stable, next), chapters.toSet()); assertEquals(2, chapters.size)
            record("catalog", chapters.joinToString("|"))
            vomicRaster(source, stable, false)
            record("chapterPages", vomicRaster(source, next, beta))
            source.logout()
            assertTrue(source.getChapterImages(stable) is SourceResult.Error)
        }
    }

    @Test fun vomicDiscoverModel() = runBlocking {
        verifyRevisions("vomic", BatchCProof.Surface.DISCOVER_MODEL) { source, beta, record ->
            source.logout()
            val label = if (beta) "Beta" else "Alpha"
            val catalog = source.discoverCatalog(true).ok()
            val facet = catalog.categories.single { it.label == "冒险" }
            val q = DiscoverQuery(DiscoverDimension.UPDATES, "最新", categoryId = facet.id)
            val first = source.discover(q).ok()
            assertEquals(beta, first.hasMore)
            assertEquals("$label category p1", first.firstBook().title)
            record("discoverCategory", facet.id + "|" + first.firstBook().title)
            val page = if (first.hasMore) 2 else 1
            val follow = source.discover(q.copy(page = page)).ok().firstBook()
            assertEquals("$label category p$page", follow.title)
            record("discoverPagination", first.hasMore.toString() + "|" + follow.title)
            val update = source.discover(q.copy(categoryId = null, feedId = "explore:1")).ok().firstBook()
            assertEquals(vomic, update.id); assertEquals("$label updates p1", update.title)
            record("discoverUpdates", update.title)
            val detail = source.getDiscoverMetadata(follow.id).ok()
            assertEquals(vomic, detail.id); assertEquals("$label synopsis", detail.description)
            record("discoverDetail", detail.id + "|" + detail.description)
            assertTrue(source.getChapterImages(vomic + "\u000142|7|1") is SourceResult.Error)
            enterSyntheticSession(source)
            val chapter = source.getChapters(detail.id).ok().single { it.title == "$label episode" }
            record("discoverRead", chapter.id + "|" + vomicRaster(source, chapter.id, beta))
            source.logout()
        }
    }

    /** Run the existing guarded image route against generated raster bytes, never actual upstream media. */
    private fun decodeOwnedRasters(pages: List<String>, source: String): String {
        val colors = mapOf("alpha.png" to Color.rgb(200, 20, 30), "beta.png" to Color.rgb(40, 180, 60),
            "a.webp" to Color.rgb(20, 90, 210), "b.webp" to Color.rgb(225, 130, 15))
        val testSecure = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertNull(request.header("Authorization")); assertNull(request.header("Cookie"))
            val endpoint = request.url
            val name = endpoint.pathSegments.last()
            assertTrue(endpoint.isHttps)
            assertTrue(endpoint.host in setOf("www.bilimanga.net", "www.vomicmh.com"))
            assertEquals("/qa/" + name, endpoint.encodedPath)
            assertTrue(name in colors)
            val mime = (if (name.endsWith(".png")) "image/png" else "image/webp").toMediaType()
            val bytes = assets.open("comic-batch-a/$name").use { it.readBytes() }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("Synthetic raster").body(bytes.toResponseBody(mime)).build()
        }.build()
        val client = OkHttpClient.Builder().addInterceptor(ManagedPublicTransfer.imageInterceptor { testSecure }).build()
        return pages.joinToString("|") { token ->
            // Bili returns a protected route. Vomic has its original authorized page URL.
            // Re-wrap that fixture URL for the existing anonymous media interceptor only
            // after testing the adapter's original image headers do not carry credentials.
            val route = if (ManagedBundleMedia.token(token)) token else requireNotNull(ManagedBundleMedia.image(source, token))
            val request = Request.Builder().url(route).build()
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



    private fun expectedBili(beta: Boolean): List<String> {
        val image = if (beta) "beta.png" else "alpha.png"
        return listOf(requireNotNull(ManagedBundleMedia.image("bilimanga", "https://www.bilimanga.net/qa/$image")))
    }

    private fun DiscoverPage.firstBook() = entries.first().book.also { assertTrue(supported) }
    private fun <T> SourceResult<T>.ok(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw AssertionError(exception.message, exception)
    }
}
