package com.example.source.sync

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.source.SourceResult
import com.example.source.impl.MangaDexSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Native adapter, atomic revision install and official protocol shape; all replies and art are synthetic. */
@RunWith(AndroidJUnit4::class)
class BatchDMangaDexDeviceTest {
    private val assets get() = InstrumentationRegistry.getInstrumentation().context.assets

    @Test fun mangaDexCore() = runBlocking {
        listOf(mapOf("coverSize" to "0256"), mapOf("coverSize" to "1024"),
            mapOf("catalogPageLimit" to "49"), mapOf("catalogPageLimit" to "501"),
            mapOf("chapterImageQuality" to "DATA-SAVER")).forEach { fields ->
            assertTrue(runCatching { ManagedNativeComic.decode("mangadex", fields) }.isFailure)
        }
        verifyRevisions(BatchDProof.Surface.CORE) { source, fixture, beta, record ->
            val searchLimit = if (beta) 3 else 2
            val results = source.search(TERM).ok()
            assertEquals((1..searchLimit).map { "mdapi:${workId(it)}" }, results.map { it.id })
            assertEquals("测试作品 1", results.first().title)
            assertEquals("Fixture Author", results.first().author)
            val search = fixture.calls.single { it.url.queryParameter("title") != null }
            assertEquals(TERM, search.url.queryParameter("title"))
            assertEquals(searchLimit.toString(), search.url.queryParameter("limit"))
            record("search", results.joinToString { "${it.id}:${it.title}" })

            val detail = source.getDetail(results.first().id).ok()
            assertEquals(results.first().id, detail.id)
            assertEquals("Fixture Author", detail.author)
            assertEquals("Test-only, independently authored story description", detail.description)
            assertEquals(listOf("Fixture Artist"), detail.comicInfo?.artists)
            val size = if (beta) 256 else 512
            assertEquals("https://$MEDIA/covers/${workId(1)}/fixture-cover.png.$size.jpg", detail.cover)
            record("detail", "${detail.id}|${detail.author}|${detail.description}|${fixture.decodedCover(detail.cover!!, size)}")

            val chapters = source.getChapters(detail.id).ok()
            assertEquals(61, chapters.size)
            assertEquals((1..61).map { "mdapich:${workId(1)}:${chapterId(it)}:$it.0" }, chapters.map { it.id })
            assertTrue(chapters.none { it.external })
            val expectedLimit = if (beta) 60 else 55
            val offsets = fixture.calls.filter { it.url.encodedPath.endsWith("/feed") }.map {
                assertEquals(expectedLimit.toString(), it.url.queryParameter("limit"))
                it.url.queryParameter("offset")!!.toInt()
            }
            assertEquals(listOf(0, expectedLimit), offsets)
            record("catalog", "${chapters.size}|${chapters.first().id}|${chapters.last().id}|$offsets")

            // The simple older chapter ID still selects the same official work's first hosted chapter.
            val oldChapterId = "mdapich:${chapterId(1)}"
            val pixels = fixture.decodeChapter(source, oldChapterId, beta)
            assertEquals(pixels, fixture.decodeChapter(source, chapters.first().id, beta))
            record("chapterPages", "${chapters.first().id}|$pixels")
            if (beta) fixture.verifyNoFallback(source, oldChapterId)
        }
    }

    @Test fun mangaDexDiscoverModel() = runBlocking {
        verifyRevisions(BatchDProof.Surface.DISCOVER_MODEL) { source, fixture, beta, record ->
            val limit = if (beta) 3 else 2
            val catalog = source.discoverCatalog(true).ok()
            val category = catalog.categories.single()
            assertEquals("md:tag:$TAG_ID", category.id)
            assertEquals("Adventure", category.label)
            assertEquals(setOf("md:latest", "md:popular", "md:new", "md:completed"), catalog.feeds.map { it.id }.toSet())
            val tagged = DiscoverQuery(DiscoverDimension.UPDATES, "最新", categoryId = category.id, includeAdult = false)
            val categoryPage = source.discover(tagged).ok()
            assertTrue(categoryPage.native && categoryPage.hasMore)
            assertEquals((1..limit).map { "mdapi:${workId(it)}" }, categoryPage.entries.map { it.book.id })
            record("discoverCategory", "${category.id}|${category.label}|${categoryPage.entries.map { it.book.id }}")

            val pinnedWork = categoryPage.entries.first().book
            val detail = source.getDetail(pinnedWork.id).ok()
            assertEquals(pinnedWork.id, detail.id)
            assertEquals("Fixture Author", detail.author)
            assertEquals(pinnedWork.cover, detail.cover)
            record("discoverDetail", "${detail.id}|${detail.author}|${detail.description}|${detail.cover}")
            val directory = source.getChapters(detail.id).ok()
            assertEquals(61, directory.size)
            record("discoverRead", fixture.decodeChapter(source, directory.first().id, beta))

            val rankOrders = linkedMapOf("md:popular" to "followedCount", "md:new" to "createdAt", "md:completed" to "followedCount")
            val rankings = rankOrders.map { (feed, order) ->
                val rank = source.discover(DiscoverQuery(DiscoverDimension.RANKING, "热门", includeAdult = false, feedId = feed)).ok()
                assertTrue(rank.native && rank.hasMore)
                assertEquals((1..limit).toList(), rank.entries.map { it.rank })
                val request = fixture.calls.last().url
                assertEquals("desc", request.queryParameter("order[$order]"))
                assertEquals(if (feed == "md:completed") "completed" else null, request.queryParameter("status[]"))
                if (feed == "md:completed") assertTrue(rank.entries.all { it.book.comicInfo?.status == "completed" })
                "$feed|${rank.entries.map { it.book.id to it.rank }}"
            }
            record("discoverRanking", rankings.joinToString(";"))

            val rankPage2 = source.discover(DiscoverQuery(DiscoverDimension.RANKING, "热门", page = 2, includeAdult = false)).ok()
            assertEquals((limit + 1..limit * 2).toList(), rankPage2.entries.map { it.rank })
            val categoryPage2 = source.discover(tagged.copy(page = 2)).ok()
            assertEquals("mdapi:${workId(limit + 1)}", categoryPage2.entries.first().book.id)
            assertEquals(limit.toString(), fixture.calls.last().url.queryParameter("offset"))
            assertEquals(categoryPage2.entries.size, rankPage2.entries.size)
            assertTrue(rankPage2.hasMore && categoryPage2.hasMore)
            record("discoverPagination", "${rankPage2.entries.map { it.rank }}|${categoryPage2.entries.map { it.book.id }}")

            val updates = source.discover(DiscoverQuery(DiscoverDimension.UPDATES, "最新", includeAdult = false, feedId = "md:latest")).ok()
            assertTrue(updates.native && updates.hasMore)
            assertEquals((1..limit).map { "mdapi:${workId(it)}" }, updates.entries.map { it.book.id })
            assertEquals((1..limit).map { "New fixture chapter $it" }, updates.entries.map { it.latestChapter })
            assertTrue(updates.entries.all { it.updatedAt != null })
            assertTrue(fixture.calls.any { it.url.encodedPath == "/chapter" })
            assertEquals((1..limit).map(::workId), fixture.calls.last().url.queryParameterValues("ids[]"))
            record("discoverUpdates", updates.entries.joinToString { "${it.book.id}:${it.latestChapter}" })
        }
    }

    private suspend fun verifyRevisions(
        surface: BatchDProof.Surface,
        exercise: suspend (MangaDexSource, Fixture, Boolean, (String, String) -> Unit) -> Unit,
    ) {
        require(Build.PRODUCT.startsWith("sdk_gphone") || Build.HARDWARE in setOf("ranchu", "goldfish"))
        val app = ApplicationProvider.getApplicationContext<Application>()
        val original = ManagedSourceCatalogRegistry.current()
        val file = File(app.noBackupFilesDir, "batch-d-mangadex-${UUID.randomUUID()}")
        val store = SourceCatalogStore(AndroidSourceCatalogStorage(file),
            SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2),
            preservesIdentities = { old, new -> new.preservesIdsFrom(old) })
        val incoming = AtomicReference(ByteArray(0))
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { incoming.get() })
        val fixture = Fixture(
            assets.open("comic-batch-a/alpha.png").use { it.readBytes() },
            assets.open("comic-batch-a/beta.png").use { it.readBytes() },
        )
        // Construct the adapter only once; rev52 reaches the same instance via its real registry default.
        val mangaDex = MangaDexSource(client = fixture.client)
        try {
            for (revision in listOf(51, 52)) {
                fixture.calls.clear()
                val snapshot = assets.open("catalog-v2-batch-d-revision-$revision.json").use { it.readBytes() }
                incoming.set(snapshot)
                assertTrue(requireNotNull(backend.refresh { true }).changed)
                val installed = requireNotNull(store.current())
                assertEquals(revision, installed.revision)
                assertArrayEquals(snapshot, installed.document)
                assertEquals("mangadex", mangaDex.id)
                val answers = linkedMapOf<String, String>()
                exercise(mangaDex, fixture, revision == 52) { operation, actual ->
                    assertTrue(actual.isNotBlank()); assertNull(answers.put(operation, actual))
                }
                answers.forEach { (op, actual) -> BatchDProof.observed(mangaDex.id, surface, op, installed.document, actual) }
                assertFalse(requireNotNull(backend.refresh { true }).changed)
            }
        } finally {
            if (original != null) ManagedSourceCatalogRegistry.install(original)
            else {
                val active = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active")
                active.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                (active.get(ManagedSourceCatalogRegistry) as MutableStateFlow<ManagedSourceCatalog?>).value = null
            }
            AtomicFile(file).delete()
        }
    }

    private class Fixture(private val original: ByteArray, private val compressed: ByteArray) {
        val calls = mutableListOf<Request>()
        @Volatile private var imageResponse = 206

        // No fixture ever proceeds to the network. DNS also fails if an unexpected code path attempts it.
        val client = OkHttpClient.Builder().dns(object : Dns {
            override fun lookup(hostname: String): List<java.net.InetAddress> = throw UnknownHostException(hostname)
        }).followRedirects(false).followSslRedirects(false).addInterceptor { chain -> reply(chain.request()) }.build()

        private fun imagePath(beta: Boolean) = if (beta) "/data-saver/$HASH/page-compressed.png" else "/data/$HASH/page-original.png"

        suspend fun decodeChapter(source: MangaDexSource, chapter: String, beta: Boolean): String {
            val url = source.getChapterImages(chapter).ok().single()
            assertEquals("https://$MEDIA${imagePath(beta)}", url)
            val headers = source.getChapterImageHeaders(chapter, listOf(url)).getValue(url)
            assertEquals(setOf("User-Agent"), headers.keys)
            val call = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
            val pixel = client.newCall(call).execute().use { response ->
                assertEquals(200, response.code)
                val bytes = requireNotNull(response.body).bytes()
                bitmap(bytes).let { bmp ->
                    try { assertEquals(2, bmp.width); assertEquals(2, bmp.height); bmp.getPixel(1, 1) }
                    finally { bmp.recycle() }
                }
            }
            assertEquals(if (beta) Color.rgb(40, 180, 60) else Color.rgb(200, 20, 30), pixel)
            return "$url|$pixel"
        }

        fun decodedCover(url: String, size: Int): Int = client.newCall(Request.Builder().url(url).build()).execute().use { res ->
            assertEquals(200, res.code)
            val bmp = bitmap(requireNotNull(res.body).bytes())
            try { assertEquals(size, bmp.width); bmp.width } finally { bmp.recycle() }
        }

        suspend fun verifyNoFallback(source: MangaDexSource, chapter: String) {
            for (denied in listOf(403, 404)) {
                imageResponse = denied
                val start = calls.size
                assertTrue(source.getChapterImages(chapter) is SourceResult.Error)
                assertEquals(listOf("/at-home/server/${chapterId(1)}", imagePath(true)), calls.drop(start).map { it.url.encodedPath })
            }
            imageResponse = 206
        }

        private fun reply(request: Request): Response {
            calls += request
            val u = request.url
            val path = u.encodedPath
            assertEquals("GET", request.method); assertEquals("https", u.scheme); assertEquals(443, u.port)
            listOf("Authorization", "Cookie", "Referer").forEach { assertNull(request.header(it)) }
            return when (u.host) {
                API -> {
                    assertEquals("application/json", request.header("Accept"))
                    val body = when {
                        path == "/manga/tag" -> data(listOf(JSONObject().put("id", TAG_ID).put("type", "tag")
                            .put("attributes", JSONObject().put("name", text("Adventure")).put("group", "genre"))))
                        path == "/manga" && u.queryParameter("title") != null -> {
                            assertEquals(TERM, u.queryParameter("title")); assertPublicManga(request)
                            val limit = u.queryParameter("limit")!!.toInt()
                            assertTrue(limit in 2..3); data((1..limit).map { work(it) }, limit = limit)
                        }
                        path == "/manga" && u.queryParameterValues("ids[]").isNotEmpty() -> {
                            assertPublicManga(request)
                            data(u.queryParameterValues("ids[]").reversed().map { value -> work(numberFrom(requireNotNull(value))) })
                        }
                        path == "/manga" -> {
                            assertPublicManga(request)
                            assertEquals("true", u.queryParameter("hasAvailableChapters"))
                            val tag = u.queryParameter("includedTags[]")
                            if (tag != null) {
                                assertEquals(TAG_ID, tag); assertEquals("OR", u.queryParameter("includedTagsMode"))
                                assertEquals("desc", u.queryParameter("order[latestUploadedChapter]"))
                            } else assertTrue(listOf("followedCount", "createdAt").any { u.queryParameter("order[$it]") == "desc" })
                            val completed = u.queryParameter("status[]") != null
                            if (completed) assertEquals("completed", u.queryParameter("status[]"))
                            val limit = u.queryParameter("limit")!!.toInt()
                            val offset = u.queryParameter("offset")!!.toInt()
                            assertTrue(limit in 2..3 && (offset == 0 || offset == limit))
                            val rows = (offset + 1..offset + limit).map { work(it, completed) }
                            data(rows, limit = limit, offset = offset, total = 8)
                        }
                        path == "/manga/${workId(1)}" -> {
                            assertEquals(listOf("cover_art", "author", "artist"), u.queryParameterValues("includes[]"))
                            JSONObject().put("result", "ok").put("data", work(1))
                        }
                        path == "/manga/${workId(1)}/feed" -> {
                            val limit = u.queryParameter("limit")!!.toInt()
                            val offset = u.queryParameter("offset")!!.toInt()
                            assertTrue(limit == 55 || limit == 60)
                            assertTrue(offset == 0 || offset == limit)
                            assertEquals("asc", u.queryParameter("order[chapter]"))
                            data((offset + 1..minOf(61, offset + limit)).map(::chapter), limit, offset, 61)
                        }
                        path == "/chapter" -> {
                            val limit = u.queryParameter("limit")!!.toInt()
                            assertTrue(limit in 2..3); assertEquals("0", u.queryParameter("offset"))
                            assertEquals(listOf("safe", "suggestive"), u.queryParameterValues("contentRating[]"))
                            assertEquals(listOf("zh", "zh-hk", "en"), u.queryParameterValues("translatedLanguage[]"))
                            assertEquals("desc", u.queryParameter("order[publishAt]"))
                            assertNotNull(u.queryParameter("publishAtSince"))
                            data((1..limit).map(::update), limit, total = 8)
                        }
                        path == "/at-home/server/${chapterId(1)}" -> JSONObject().put("result", "ok")
                            .put("baseUrl", "https://$MEDIA").put("chapter", JSONObject().put("hash", HASH)
                                .put("data", list("page-original.png")).put("dataSaver", list("page-compressed.png")))
                        else -> throw AssertionError("Unexpected official synthetic endpoint $path")
                    }
                    response(request, 200, "application/json", body.toString().toByteArray())
                }
                MEDIA -> when (path) {
                    imagePath(false), imagePath(true) -> {
                        val bytes = if (path == imagePath(true)) compressed else original
                        if (request.header("Range") == null) response(request, 200, "image/png", bytes)
                        else {
                            assertEquals("bytes=0-63", request.header("Range"))
                            if (imageResponse != 206) response(request, imageResponse, "text/plain", byteArrayOf())
                            else response(request, 206, "image/png", bytes.copyOf(64), "bytes 0-63/${bytes.size}")
                        }
                    }
                    "/covers/${workId(1)}/fixture-cover.png.256.jpg" -> response(request, 200, "image/jpeg", makeCover(256))
                    "/covers/${workId(1)}/fixture-cover.png.512.jpg" -> response(request, 200, "image/jpeg", makeCover(512))
                    else -> throw AssertionError("Unexpected test CDN endpoint $path")
                }
                else -> throw AssertionError("Unexpected test origin ${u.host}")
            }
        }

        private fun assertPublicManga(request: Request) {
            assertEquals(listOf("safe", "suggestive"), request.url.queryParameterValues("contentRating[]"))
            assertEquals(listOf("cover_art", "author", "artist"), request.url.queryParameterValues("includes[]"))
        }

        private fun work(index: Int, completed: Boolean = false): JSONObject = JSONObject()
            .put("id", workId(index)).put("type", "manga")
            .put("attributes", JSONObject().put("title", text("Fixture Work $index"))
                .put("altTitles", JSONArray().put(JSONObject().put("zh-hans", "测试作品 $index")))
                .put("description", text("Test-only, independently authored story description"))
                .put("status", if (completed) "completed" else "ongoing").put("originalLanguage", "en")
                .put("contentRating", "safe"))
            .put("relationships", JSONArray()
                .put(relation("cover_art", "00000000-0000-4000-9000-000000000001", JSONObject().put("fileName", "fixture-cover.png")))
                .put(relation("author", "00000000-0000-4000-9000-000000000002", JSONObject().put("name", "Fixture Author")))
                .put(relation("artist", "00000000-0000-4000-9000-000000000003", JSONObject().put("name", "Fixture Artist"))))

        private fun chapter(index: Int): JSONObject = JSONObject().put("id", chapterId(index)).put("type", "chapter")
            .put("attributes", JSONObject().put("title", "Fixture Chapter $index").put("volume", "1")
                .put("chapter", "$index").put("pages", 1).put("translatedLanguage", "zh").put("externalUrl", JSONObject.NULL))
            .put("relationships", JSONArray().put(relation("manga", workId(1))))

        private fun update(index: Int): JSONObject {
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
            val updated = iso.format(Date(System.currentTimeMillis() - 60_000 - index * 1000))
            return JSONObject().put("id", chapterId(index)).put("type", "chapter")
                .put("attributes", JSONObject().put("title", "New fixture chapter $index").put("chapter", "$index").put("publishAt", updated))
                .put("relationships", JSONArray().put(relation("manga", workId(index))))
        }

        private fun relation(type: String, id: String, attrs: JSONObject? = null) = JSONObject().put("type", type).put("id", id)
            .apply { if (attrs != null) put("attributes", attrs) }
        private fun data(rows: List<JSONObject>, limit: Int = rows.size, offset: Int = 0, total: Int = rows.size) = JSONObject()
            .put("result", "ok").put("response", "collection").put("data", JSONArray(rows)).put("limit", limit)
            .put("offset", offset).put("total", total)
        private fun makeCover(size: Int): ByteArray {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            return try {
                bmp.eraseColor(Color.rgb(90, 80, 170)); ByteArrayOutputStream().use { out ->
                    check(bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)); out.toByteArray()
                }
            } finally { bmp.recycle() }
        }
        private fun response(request: Request, code: Int, mime: String, body: ByteArray, range: String? = null): Response =
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Batch D synthetic")
                .header("Content-Type", mime).apply { if (range != null) header("Content-Range", range) }
                .body(body.toResponseBody(mime.toMediaType())).build()
    }

    private companion object {
        const val API = "api.mangadex.org"
        const val MEDIA = "uploads.mangadex.org"
        const val TERM = "测试 & Fixture"
        const val TAG_ID = "00000000-0000-4000-8000-000000000001"
        const val HASH = "c1a1100ba7c4a5a5c0ffee000000000"
        fun workId(i: Int) = "80000000-0000-4000-8000-${i.toString().padStart(12, '0')}"
        fun chapterId(i: Int) = "90000000-0000-4000-8000-${i.toString().padStart(12, '0')}"
        fun numberFrom(work: String) = work.substringAfterLast('-').toInt().also { require(workId(it) == work) }
        fun text(s: String) = JSONObject().put("en", s)
        fun list(vararg strings: String) = JSONArray(strings.toList())
        fun bitmap(bytes: ByteArray): Bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }
}

private fun <T> SourceResult<T>.ok(): T = when (this) {
    is SourceResult.Success -> data
    is SourceResult.Error -> throw AssertionError(exception.message, exception)
}
