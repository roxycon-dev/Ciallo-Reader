package com.example.discover

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.AtomicFile
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.source.ComicSource
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.source.sync.AndroidSourceCatalogStorage
import com.example.source.sync.ManagedPublicDocumentTransport
import com.example.source.sync.ManagedPublicTransfer
import com.example.source.sync.ManagedRuntimeCatalogBackend
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogDecoder
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.SourceCatalogFetcher
import com.example.source.sync.SourceCatalogStore
import com.example.source.sync.SourceCatalogVerifier
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android VM, adapter, repository store and bitmap codecs. No Compose, taps or production navigation. */
@RunWith(AndroidJUnit4::class)
class ManagedDiscoverRuntimeDeviceTest {
    private val id = "repo_fixture_comic"
    private val ebook = "repo_fixture_ebook"
    private val host = "catalog-fixtures.example.org"
    private val bookPath = "/fixtures/comic/selected"
    private val chapterPath = "$bookPath/chapter"
    private val imagePath = "$chapterPath/page.png"
    private val calls = CopyOnWriteArrayList<HttpUrl>()

    private fun document(revision: Int): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets
            .open("catalog-v2-discover-revision-$revision.json").use { it.readBytes() }

    private fun html() = ManagedPublicDocumentTransport { url ->
        require(url.host == host && url.isHttps)
        calls += url
        val segments = url.pathSegments
        val path = url.encodedPath
        val markup = if (segments.firstOrNull() == "discover") {
            val layout = segments[1]
            require(layout == "old" || layout == "new")
            val route = segments.last()
            val card = when (route) {
                "chart" -> {
                    val param = if (layout == "old") "page" else "p"
                    assertEquals(setOf(param), url.queryParameterNames)
                    when (url.queryParameter(param)) {
                        "1" -> "chart-1"
                        "2" -> "chart-2"
                        else -> error("Unexpected chart page")
                    }
                }
                "adventure", "updates", "picks" -> {
                    assertEquals(0, url.querySize)
                    route
                }
                else -> error("Unexpected controlled feed")
            }
            val next = if (card == "chart-1") {
                val param = if (layout == "old") "page" else "p"
                "<a class='next' href='?$param=2'>Next</a>"
            } else ""
            val target = if (route == "adventure") bookPath else "/fixtures/comic/$card"
            "<div class='row-$layout'><a href='$target'><span class='title'>$layout $card</span></a></div>$next"
        } else when (path) {
            bookPath -> "<h1>Same-origin selected work</h1><div class='chapter'><a href='$chapterPath'>Chapter</a></div>"
            chapterPath -> "<div class='page'><img src='$imagePath'><img src='https://foreign.example.org/refused.png'></div>"
            else -> {
                require(segments.size == 3 && segments[0] == "fixtures" && segments[1] == "comic" &&
                    segments[2] in setOf("chart-1", "chart-2", "updates", "picks"))
                "<h1>Observed card metadata</h1>"
            }
        }
        Jsoup.parse(markup, url.toString())
    }

    @Test fun verifiedSnapshotsReachTheActualAndroidDiscoverViewModel() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = "qa-discover-model-" + UUID.randomUUID()
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir() = File(app.cacheDir, scope)
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences("$scope-$name", mode)
        }
        val store = DiscoverStore(isolated)
        val file = File(app.noBackupFilesDir, scope)
        val prior = ManagedSourceCatalogRegistry.current()
        val manager = SourceManager()
        val model = withContext(Dispatchers.Main) { DiscoverViewModel(manager, store, DiscoverPartition.COMIC) }
        val next = AtomicReference(document(15))
        val transport = html()
        val backend = ManagedRuntimeCatalogBackend(
            store = SourceCatalogStore(AndroidSourceCatalogStorage(file),
                SourceCatalogVerifier(engine = 2, schema = 2,
                    decodeSources = { ManagedSourceCatalogDecoder.decodeV2(it, transport) }),
                preservesIdentities = { previous, candidate -> candidate.preservesIdsFrom(previous) }),
            fetcher = SourceCatalogFetcher { next.get() },
            publish = { snapshot ->
                ManagedSourceCatalogRegistry.install(snapshot)
                manager.installOfficialCatalogSources(snapshot.publicSources, pausedSourceIds = snapshot.pausedSourceIds)
            },
        )
        val records = linkedMapOf<Pair<String, Int>, Sample>()
        fun record(operation: String, revision: Int, path: String, result: String, bookId: String? = null) {
            val request = calls.lastOrNull { it.encodedPath == path } ?: error("Expected controlled request to $path")
            check(records.put(operation to revision, Sample(request.toString(), result, bookId)) == null)
        }
        suspend fun waitFor(title: String): DiscoverState = withTimeout(15_000) {
            model.state.first { state -> !state.loading && state.entries.any { it.book.title == title } }
        }
        suspend fun chart() = withContext(Dispatchers.Main) {
            model.configure(id, DiscoverDimension.RANKING, "热门", feedId = "fixture-rank")
        }
        suspend fun checkRevision(revision: Int, layout: String) {
            val root = "/discover/$layout"
            val param = if (layout == "old") "page" else "p"
            val first = waitFor("$layout chart-1")
            assertEquals(listOf("$layout chart-1"), first.entries.map { it.book.title })
            assertEquals("冒险", first.catalogs.getValue(id).categories.single { it.id == "fixture-adventure" }.label)
            assertTrue(id in first.more)
            assertEquals("1", calls.last { it.encodedPath == "$root/chart" }.queryParameter(param))
            record("discoverRanking", revision, "$root/chart", "$layout chart-1")
            withContext(Dispatchers.Main) { model.more() }
            val paged = waitFor("$layout chart-2")
            assertEquals(listOf("$layout chart-1", "$layout chart-2"), paged.entries.map { it.book.title })
            assertFalse(id in paged.more)
            assertEquals("2", calls.last { it.encodedPath == "$root/chart" }.queryParameter(param))
            record("discoverPagination", revision, "$root/chart", "$layout chart-2")

            for ((feed, path, operation) in listOf(
                Triple("fixture-pick", "picks", "discoverRecommendation"),
                Triple("fixture-updates", "updates", "discoverUpdates"),
            )) {
                withContext(Dispatchers.Main) {
                    if (feed == "fixture-pick") model.configure("aggregate", DiscoverDimension.UPDATES, "最新", feedId = "native")
                    else model.configure(id, DiscoverDimension.UPDATES, "最新", feedId = feed)
                }
                assertEquals(id, waitFor("$layout $path").entries.single().book.sourceId)
                record(operation, revision, "$root/$path", "$layout $path")
            }
            withContext(Dispatchers.Main) {
                model.configure(id, DiscoverDimension.UPDATES, "最新", categoryId = "fixture-adventure")
            }
            val work = waitFor("$layout adventure").entries.single().book
            assertEquals(id, work.sourceId)
            assertEquals(bookPath, work.id)
            record("discoverCategory", revision, "$root/adventure", work.title, work.id)
            val source = manager.getSource(work.sourceId) as ComicSource
            val detail = source.getDetail(work.id).success()
            assertEquals(work.sourceId, detail.sourceId)
            assertEquals(work.id, detail.id)
            assertEquals("Same-origin selected work", detail.title)
            record("discoverDetail", revision, bookPath, detail.title, detail.id)

            val chapter = source.getChapters(detail.id).success().single()
            assertEquals(chapterPath, chapter.id)
            val route = source.getChapterImages(chapter.id).success().single().toHttpUrl()
            assertTrue(ManagedPublicTransfer.isRoute(route))
            assertEquals("https://$host$imagePath", route.queryParameter("target"))
            val imageHash = withContext(Dispatchers.IO) { verifyPixels(route) }
            record("discoverRead", revision, imagePath, "${chapter.id}|$imageHash|2x2", detail.id)
        }

        try {
            assertTrue(requireNotNull(backend.refresh { true }).changed)
            assertTrue(manager.availableSources.value.any { it.id == ebook })
            chart()
            checkRevision(15, "old")
            chart()
            waitFor("old chart-2")
            val previousCalls = calls.count { it.encodedPath.startsWith("/discover/old/") }

            next.set(document(16))
            assertTrue(requireNotNull(backend.refresh { true }).changed)
            assertNotNull(manager.getSource(ebook))
            assertFalse(manager.availableSources.value.any { it.id == ebook })
            chart()
            checkRevision(16, "new")
            assertEquals(previousCalls, calls.count { it.encodedPath.startsWith("/discover/old/") })
            writeProof(app, records)
        } finally {
            withContext(Dispatchers.Main) { model.viewModelScope.cancel() }
            store.clearCache()
            app.deleteSharedPreferences("$scope-discover_cache")
            app.deleteSharedPreferences("$scope-discover_preferences")
            AtomicFile(file).delete()
            if (prior != null) ManagedSourceCatalogRegistry.install(prior)
            else {
                val active = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active")
                active.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                (active.get(ManagedSourceCatalogRegistry) as MutableStateFlow<ManagedSourceCatalog?>).value = null
            }
        }
    }

    private fun verifyPixels(route: HttpUrl): String {
        val target = "https://$host$imagePath".toHttpUrl()
        val color = Color.rgb(18, 71, 167)
        val original = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        original.eraseColor(color)
        val png = ByteArrayOutputStream().use {
            check(original.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
        original.recycle()
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(target, request.url)
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            calls += request.url
            Response.Builder().request(request).code(200).protocol(Protocol.HTTP_1_1)
                .message("Controlled image").body(png.toResponseBody("image/png".toMediaType())).build()
        }.build()
        val client = OkHttpClient.Builder().addInterceptor(ManagedPublicTransfer.imageInterceptor { transport }).build()
        val bytes = client.newCall(Request.Builder().url(route).header("Cookie", "test-only-caller-cookie").build())
            .execute().use { requireNotNull(it.body).bytes() }
        assertArrayEquals(png, bytes)
        val decoded = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        try {
            assertEquals(2, decoded.width)
            assertEquals(2, decoded.height)
            assertEquals(color, decoded.getPixel(0, 0))
        } finally { decoded.recycle() }
        return digest(bytes)
    }

    private data class Sample(val request: String, val observation: String, val bookId: String?)

    private fun writeProof(app: Application, records: Map<Pair<String, Int>, Sample>) {
        if (InstrumentationRegistry.getArguments().getString("catalogProof") != "true") return
        val apk = File(app.applicationInfo.sourceDir).inputStream().buffered().use { input ->
            val sha = MessageDigest.getInstance("SHA-256")
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(bytes)
                if (count == -1) break
                sha.update(bytes, 0, count)
            }
            sha.digest().hex()
        }
        val folder = File(requireNotNull(app.getExternalFilesDir(null)), "discover-model-proof-" + UUID.randomUUID())
        check(folder.mkdir())
        val operations = JSONObject()
        val emulator = android.os.Build.FINGERPRINT.startsWith("generic") || android.os.Build.MODEL.contains("sdk_gphone")
        // Deliberately not the UI gate origin, even though this uses real Android.
        val origin = if (emulator) "android-emulator-controlled-model" else "android-device-controlled-model"
        for (op in records.keys.map { it.first }.distinct()) {
            val pair = JSONObject()
            for ((label, revision) in listOf("before" to 15, "after" to 16)) {
                val sample = records.getValue(op to revision)
                val fileName = "$id-$op-$revision.json"
                val json = JSONObject().put("sourceId", id).put("operation", op)
                    .put("outcome", "success").put("revision", revision).put("origin", origin).put("apkSha256", apk)
                    .put("surface", "android-discover-viewmodel-no-compose")
                    .put("request", sample.request).put("bookId", sample.bookId)
                    .put("resultDigest", digest(sample.observation.toByteArray(Charsets.UTF_8)))
                File(folder, fileName).writeText(json.toString())
                pair.put(label, fileName)
            }
            operations.put(op, pair)
        }
        val manifest = JSONObject().put("schema", 1).put("sourceId", id).put("apkSha256", apk)
            .put("beforeRevision", 15).put("afterRevision", 16).put("uiTested", false)
            .put("catalogBeforeSha256", digest(document(15))).put("catalogAfterSha256", digest(document(16)))
            .put("pausedEbookStillRegistered", true)
            .put("observations", operations)
        File(folder, "discover-model-proof.json").writeText(manifest.toString())
        android.util.Log.i("ManagedDiscoverQA", "Model proof committed to ${folder.name}")
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).hex()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun <T> SourceResult<T>.success(): T =
        if (this is SourceResult.Success) data else throw AssertionError(this.toString())
}
