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
class BatchABundledComicDeviceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val assets get() = InstrumentationRegistry.getInstrumentation().context.assets
    private val ai = "https://www.alipaypay.com/772424873.html"
    private val mid = "bTo0Mg"

    private suspend fun verifyRevisions(
        key: String,
        surface: BatchAProof.Surface,
        test: suspend (JsComicSource, Boolean, (String, String) -> Unit) -> Unit,
    ) {
        val originals = ManagedSourceCatalogRegistry.current()
        val file = File(app.noBackupFilesDir, "batch-a-comic-" + UUID.randomUUID())
        val store = SourceCatalogStore(AndroidSourceCatalogStorage(file),
            SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2),
            preservesIdentities = { old, new -> new.preservesIdsFrom(old) })
        val incoming = AtomicReference(ByteArray(0))
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { incoming.get() })
        val adapter = app.assets.open("js_extra/$key.js").bufferedReader().use { it.readText() }
        val fixture = assets.open("comic-batch-a/response-fixtures.js").bufferedReader().use { it.readText() }
        val script = adapter + "\n" + fixture + "\n" +
            "Network.get = async (url, headers) => batchAResponse('$key', url, headers);"
        // Created only once: real bridge switches the profile on this same QuickJS source.
        val source = JsComicSource(app, key, "Batch A " + key, "fixture", script, loginRequired = false,
            apkOwnsAiManhuaSearch = key == "aimanhua", apkOwnsManagedProfile = true)
        try {
            for (revision in listOf(21, 22)) {
                val snapshot = assets.open("catalog-v2-batch-a-revision-$revision.json").use { it.readBytes() }
                incoming.set(snapshot)
                assertTrue(requireNotNull(backend.refresh { true }).changed)
                val installed = requireNotNull(store.current())
                assertEquals(revision, installed.revision)
                assertArrayEquals(snapshot, installed.document)
                assertEquals("js_$key", source.id)
                val answers = linkedMapOf<String, String>()
                test(source, revision == 22) { operation, actual ->
                    assertTrue(actual.isNotBlank()); assertNull(answers.put(operation, actual))
                }
                answers.forEach { (op, actual) -> BatchAProof.observed(source.id, surface, op, installed.document, actual) }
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

    @Test fun aiManhuaCore() = runBlocking {
        verifyRevisions("aimanhua", BatchAProof.Surface.CORE) { source, beta, record ->
            val label = if (beta) "Beta" else "Alpha"
            val stable = ai + "\u0001https://www.alipaypay.com/772424873/7.html"
            val locked = stable.replace("/7.html", "/8.html")
            val next = stable.replace("/7.html", if (beta) "/9.html" else "/6.html")
            val real = source.search("魔棒物语").ok().single()
            assertEquals(ai, real.id); assertEquals("魔棒物语", real.title)
            assertTrue(source.search("步天歌").ok().isEmpty())
            assertEquals(listOf("诺尔的情歌", "浴火重生"), source.search("Song of The Sky Pacers").ok().map { it.title })
            assertEquals(listOf("囚笼正传", "错位的霸权", "囚笼之爱", "面纱里的影"),
                source.search("Bu Tian Ge").ok().map { it.title })
            val order = source.search("Batch Fixture").ok().map { it.title }
            val expected = listOf("First original result", "Second original result")
            assertEquals(if (beta) expected.reversed() else expected, order)
            record("search", order.joinToString("|"))
            val detail = source.getDetail(real.id).ok()
            assertEquals(ai, detail.id); assertEquals("$label Artist", detail.author); assertEquals("$label synopsis", detail.description)
            record("detail", listOf(detail.id, detail.author, detail.description).joinToString("|"))
            val chapters = source.getChapters(ai).ok().map { it.id }
            assertEquals(setOf(stable, next), chapters.toSet()); assertEquals(2, chapters.size)
            record("catalog", chapters.joinToString("|"))
            val pages = source.getChapterImages(stable).ok()
            assertEquals(aiPages(beta), pages)
            assertTrue(source.getChapterImages(locked) is SourceResult.Error)
            record("chapterPages", decodeOwnedRasters(pages))
        }
    }

    @Test fun aiManhuaDiscoverModel() = runBlocking {
        verifyRevisions("aimanhua", BatchAProof.Surface.DISCOVER_MODEL) { source, beta, record ->
            val dir = source.discoverCatalog(true).ok()
            val category = dir.categories.single { it.label == (if (beta) "New" else "Old") }
            val page = if (beta) 2 else 1
            val rank = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "ranking:hot")
            val selected = source.discover(DiscoverQuery(DiscoverDimension.UPDATES, "最新", page = page,
                categoryId = category.id)).ok().onlyBook()
            assertTrue(selected.id.endsWith(if (beta) "/772424873.html" else "/42.html"))
            record("discoverCategory", category.id + "|" + selected.id)
            val ranked = source.discover(rank).ok()
            val rankCard = ranked.onlyBook()
            assertTrue(rankCard.id.endsWith(if (beta) "/43.html" else "/42.html"))
            record("discoverRanking", rankCard.id)
            assertEquals(beta, ranked.hasMore)
            val follow = if (ranked.hasMore) source.discover(rank.copy(page = 2)).ok().onlyBook() else rankCard
            assertTrue(follow.id.endsWith(if (beta) "/772424873.html" else "/42.html"))
            record("discoverPagination", ranked.hasMore.toString() + "|" + follow.id)
            val update = source.discover(rank.copy(dimension = DiscoverDimension.UPDATES, range = "最新", feedId = "explore:0", page = page))
                .ok().onlyBook()
            assertEquals(follow.id, update.id); record("discoverUpdates", update.id)
            val pick = source.discover(rank.copy(feedId = "recommend")).ok().onlyBook()
            assertEquals(follow.id, pick.id); record("discoverRecommendation", pick.id)
            val label = if (beta) "Beta" else "Alpha"
            for (entry in listOf(selected, follow, update, pick)) {
                assertEquals("$label synopsis", source.getDiscoverMetadata(entry.id).ok().description)
            }
            val d = source.getDiscoverMetadata(follow.id).ok()
            record("discoverDetail", d.id + "|" + d.description)
            val chapter = source.getChapters(follow.id).ok().single { it.title == "Stable chapter" }
            val pages = source.getChapterImages(chapter.id).ok()
            assertEquals(aiPages(beta), pages)
            record("discoverRead", chapter.id + "|" + decodeOwnedRasters(pages))
        }
    }

    @Test fun xipiCore() = runBlocking {
        verifyRevisions("xipi", BatchAProof.Surface.CORE) { source, beta, record ->
            val label = if (beta) "Beta" else "Alpha"
            val stable = mid + "\u0001bTo0Mi1jOjc-fixture"
            val next = mid + "\u0001" + if (beta) "bTo0Mi1jOjk-fixture" else "bTo0Mi1jOjY-fixture"
            val locked = mid + "\u0001bTo0Mi1jOjg-fixture"
            val search = source.search("Batch Fixture").ok().single()
            assertEquals(mid, search.id); assertEquals("Search $label", search.title)
            record("search", search.id + "|" + search.title)
            val d = source.getDetail(mid).ok()
            assertEquals(mid, d.id); assertEquals("$label Artist", d.author); assertEquals("$label synopsis", d.description)
            val tags = d.comicInfo?.tags.orEmpty()
            assertTrue(tags.any { it.endsWith("$label Region") } && tags.any { it.endsWith("$label Genre") })
            record("detail", listOf(d.id, d.author, d.description, tags.joinToString("|")).joinToString("|"))
            val chapters = source.getChapters(mid).ok().map { it.id }
            assertEquals(setOf(stable, next), chapters.toSet()); assertEquals(2, chapters.size)
            record("catalog", chapters.joinToString("|"))
            assertEquals(xipiPages(false), source.getChapterImages(stable).ok())
            val pages = source.getChapterImages(next).ok()
            assertEquals(xipiPages(beta), pages)
            assertTrue(source.getChapterImages(locked) is SourceResult.Error)
            record("chapterPages", decodeOwnedRasters(pages))
        }
    }

    @Test fun xipiDiscoverModel() = runBlocking {
        verifyRevisions("xipi", BatchAProof.Surface.DISCOVER_MODEL) { source, beta, record ->
            val catalog = source.discoverCatalog(true).ok()
            val area = catalog.categories.single { it.label == "Fixture region" }
            val topic = catalog.categories.single { it.label == "Fixture genre" }
            val page = if (beta) 2 else 1
            val label = if (beta) "Beta" else "Alpha"
            val browse = DiscoverQuery(DiscoverDimension.UPDATES, "最新", page = page)
            val region = source.discover(browse.copy(categoryId = area.id)).ok().onlyBook()
            val genre = source.discover(browse.copy(categoryId = topic.id)).ok().onlyBook()
            assertTrue(region.title.endsWith(if (beta) "-region21" else "-region11"))
            assertTrue(genre.title.endsWith(if (beta) "-genre25" else "-genre15"))
            record("discoverCategory", region.title + "|" + genre.title)
            val updates = source.discover(browse.copy(feedId = "explore:0")).ok().onlyBook()
            assertEquals("$label updated-all-p$page", updates.title); record("discoverUpdates", updates.title)
            val charts = listOf("热门" to "popular-all", "新作" to "latest-all", "完结" to "popular-completed")
            val ranking = charts.mapIndexed { index, (range, marker) ->
                val result = source.discover(DiscoverQuery(DiscoverDimension.RANKING, range,
                    page = page, feedId = "explore:" + (index + 1))).ok().onlyBook()
                assertEquals("$label $marker-p$page", result.title)
                result
            }
            record("discoverRanking", ranking.joinToString("|") { it.title })
            val p1 = source.discover(browse.copy(page = 1, feedId = "explore:0")).ok()
            assertEquals(beta, p1.hasMore)
            val chosen = if (p1.hasMore) source.discover(browse.copy(page = 2, feedId = "explore:0")).ok().onlyBook() else p1.onlyBook()
            assertEquals("$label updated-all-p$page", chosen.title)
            record("discoverPagination", p1.hasMore.toString() + "|" + chosen.title)
            val detail = source.getDiscoverMetadata(chosen.id).ok()
            assertEquals("$label synopsis", detail.description)
            record("discoverDetail", detail.id + "|" + detail.description)
            val chapter = source.getChapters(chosen.id).ok().single { it.title == "$label episode" }
            val pages = source.getChapterImages(chapter.id).ok()
            assertEquals(xipiPages(beta), pages)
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
            if (endpoint.host == "dm.iqtao.cn") assertEquals("/qa/" + name, endpoint.encodedPath)
            else {
                assertTrue(endpoint.host in setOf("hip-tx-s1.s3imgs.top", "hip-tx-1.s3imgs.top"))
                assertEquals("/i/fixture/" + name, endpoint.encodedPath)
            }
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

    private fun aiPages(beta: Boolean) = listOf(imageToken("aimanhua",
        "https://dm.iqtao.cn/qa/" + (if (beta) "beta" else "alpha") + ".png"))
    private fun xipiPages(beta: Boolean) = listOf("a", "b").map { page ->
        imageToken("xipi", "https://hip-tx-" + (if (beta) "1" else "s1") + ".s3imgs.top/i/fixture/$page.webp")
    }
    private fun imageToken(source: String, url: String) = requireNotNull(ManagedBundleMedia.image(source, url))
    private fun DiscoverPage.onlyBook() = entries.single().book.also { assertTrue(supported) }
    private fun <T> SourceResult<T>.ok(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw AssertionError(exception.message, exception)
    }
}
