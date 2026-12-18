package com.example.source.sync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.Bookmark
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.library.ComicDownloadManager
import com.example.library.resolveComickWorkerSource
import com.example.source.ComicSource
import com.example.source.SearchBook
import com.example.source.SourceException
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.source.impl.ManagedComickSource
import com.example.source.js.JsComicSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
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

/** Owned fixtures only. No DNS, origin traffic, or evaluation of a copied script. */
@RunWith(AndroidJUnit4::class)
class LegacyComickMigrationDeviceTest {
    @Test fun legacyComickCoreMediaAndShelfTwoSnapshots() = runBlocking {
        val qa = scenario()
        val db = Room.inMemoryDatabaseBuilder(qa.app, AppDatabase::class.java).build()
        try {
            val dao = db.bookDao()
            val page = File(qa.directory, "offline-page.png").apply { writeBytes(qa.png(2, 1)) }
            val row = dao.insertBook(Book(title = "Owned offline chapter", filePath = page.absolutePath,
                scrollOffset = 145, contentType = "COMIC", sourceId = SOURCE, comicId = BOOK, comicChapterId = CHAPTER)).toInt()
            dao.insertBookmark(Bookmark(bookId = row, chapterIndex = 0, scrollOffset = 145, title = "Saved", snippet = "Owned page"))
            val saved = requireNotNull(dao.getBookByFilePath(page.absolutePath))
            val marks = dao.getBookmarksForBook(row).first()
            val originalTaskId = ComicDownloadManager.taskId(qa.savedBook, CHAPTER)
            val originalPage = page.readBytes()
            assertSame(qa.stock, qa.manager.getSource(SOURCE))

            val first = qa.refresh(71)
            val before = qa.verifyCore(first, "blue")
            val second = qa.refresh(72)
            val after = qa.verifyCore(second, "green")
            assertNotSame(first, second)
            assertNotEquals(before, after)
            assertEquals(saved, dao.getBookByFilePath(page.absolutePath))
            assertEquals(marks, dao.getBookmarksForBook(row).first())
            assertArrayEquals(originalPage, page.readBytes())
            assertEquals(originalTaskId, ComicDownloadManager.taskId(qa.savedBook, CHAPTER))
            assertEquals(SOURCE, qa.manager.activeSource.value?.id)
            assertEquals(38, qa.installed.sources.size)

            // A rejected revision cannot replace either the persisted bytes or the active provider.
            val previousRecord = qa.storage.read()
            qa.next = qa.asset(73).toString(Charsets.UTF_8)
                .replace("\"discoverRowsKey\"", "\"unexpectedField\"").toByteArray()
            assertTrue(runCatching { qa.backend.refresh { true } }.exceptionOrNull() is SourceCatalogSyncException)
            assertSame(second, qa.manager.getSource(SOURCE))
            assertArrayEquals(previousRecord, qa.storage.read())
            assertArrayEquals(qa.asset(72), qa.store.current()?.document)
            assertEquals(72, qa.backend.restore()?.revision)
            assertEquals(after, qa.verifyCore(second, "green"))
        } finally {
            db.close()
            qa.close()
        }
    }

    @Test fun legacyComickDiscoverTwoSnapshotsAndGates() = runBlocking {
        val qa = scenario()
        try {
            assertNotEquals(qa.verifyDiscover(qa.refresh(71), "blue"), qa.verifyDiscover(qa.refresh(72), "green"))
            val source = requireNotNull(qa.manager.getSource(SOURCE)) as ComicSource
            qa.markup = "gate"
            assertTrue(source.search(QUERY) is SourceResult.Error)
            assertTrue(source.getDetail(BOOK) is SourceResult.Error)
            assertTrue(source.getChapters(BOOK) is SourceResult.Error)
            assertTrue(source.getChapterImages(CHAPTER) is SourceResult.Error)
            assertTrue(source.discover(qa.updates) is SourceResult.Error)
            qa.markup = "hidden"
            assertTrue(source.search(QUERY) is SourceResult.Error)
            assertTrue(source.discover(qa.updates) is SourceResult.Error)
            qa.markup = "http"
            val refused = source.getChapterImages(CHAPTER)
            assertTrue(refused is SourceResult.Error && refused.exception is SourceException.NetworkError)
            qa.markup = "locked-payload"
            val locked = source.getChapterImages(CHAPTER)
            assertTrue(locked is SourceResult.Error && locked.exception == SourceException.LoginRequired)
        } finally { qa.close() }
    }

    @Test fun legacyComickPauseAndLocalCollisionUseSameWorkerOwnership() = runBlocking {
        val qa = scenario()
        try {
            val replacement = qa.refresh(71)
            assertSame(replacement, qa.worker())
            qa.manager.setSourceEnabled(SOURCE, false)
            assertNull(qa.worker())
            val afterSync = qa.refresh(72)
            assertFalse(qa.manager.isSourceEnabled(SOURCE))
            assertFalse(qa.manager.availableSources.value.any { it.id == SOURCE })
            assertNull(qa.worker(cached = qa.stock))
            qa.manager.setSourceEnabled(SOURCE, true)
            assertSame(afterSync, qa.worker(cached = qa.stock))
            qa.refresh(73)
            assertEquals(setOf(SOURCE), qa.manager.pausedOfficialSourceIds.value)
            assertNotNull(qa.manager.getSource(SOURCE))
            assertTrue(qa.manager.availableSources.value.none { it.id == SOURCE })
            assertTrue(qa.manager.isSourceEnabled(SOURCE))
            assertNull(qa.worker(cached = replacement))

            qa.manager.registerCustomSource(qa.user)
            assertSame(qa.user, qa.manager.getSource(SOURCE))
            assertTrue(qa.manager.availableSources.value.any { it === qa.user })
            assertTrue(qa.manager.pausedOfficialSourceIds.value.isEmpty())
            assertSame(qa.user, qa.worker(cached = replacement))
            assertSame(qa.user, qa.worker(manager = SourceManager(), cached = qa.user))
            assertSame(qa.stock, resolveComickWorkerSource(SourceManager(), null, replacement) { qa.stock })
            assertTrue(qa.requests.isEmpty())
        } finally { qa.close() }
    }

    private suspend fun scenario(): OwnedScenario {
        val qa = OwnedScenario(ApplicationProvider.getApplicationContext())
        qa.manager.registerSource(qa.stock)
        return qa
    }

    private class OwnedScenario(val app: Context) {
        val directory = File(app.cacheDir, "owned-comick-migration-" + UUID.randomUUID()).apply { mkdirs() }
        val storage = AndroidSourceCatalogStorage(File(directory, "runtime.json"))
        val manager = SourceManager()
        val stock = JsComicSource(app, "comick", "Legacy placeholder", "0", script = "")
        val user = JsComicSource(app, "comick", "Owned local fixture", "0", script = "", importedClassName = "Test")
        val savedBook = SearchBook(id = BOOK, sourceId = SOURCE, title = "Owned Work", author = "Owned Author")
        val updates = DiscoverQuery(DiscoverDimension.UPDATES, DiscoverDimension.UPDATES.ranges.first())
        val requests = java.util.concurrent.CopyOnWriteArrayList<HttpUrl>()
        @Volatile var markup = ""
        lateinit var next: ByteArray
        lateinit var installed: ManagedSourceCatalog

        private val fixtureClient = OkHttpClient.Builder().addInterceptor { respond(it.request()) }.build()
        private val pageLoader = OkHttpClient.Builder()
            .addInterceptor(ManagedPublicTransfer.imageInterceptor { fixtureClient })
            .addInterceptor { error("Protected media attempted outer-client networking") }
            .build()
        val store = SourceCatalogStore(storage,
            SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = { sources ->
                ManagedSourceCatalogDecoder.decodeV2(
                    sources,
                    transport = ManagedPublicDocumentTransport { error("Not a repo_ fixture") },
                    comickTestClient = fixtureClient,
                )
            }),
            preservesIdentities = { old, new -> new.preservesIdsFrom(old) })
        val backend = ManagedRuntimeCatalogBackend(
            store,
            SourceCatalogFetcher { next },
            publish = { snapshot ->
                installed = snapshot
                manager.installOfficialCatalogSources(snapshot.publicSources, snapshot.comickReplacement, snapshot.pausedSourceIds)
            },
        )

        fun asset(revision: Int) = InstrumentationRegistry.getInstrumentation().context.assets
            .open("catalog-v2-legacy-comick-owned-$revision.json").use { it.readBytes() }

        suspend fun refresh(revision: Int): ManagedComickSource {
            next = asset(revision)
            val refresh = requireNotNull(backend.refresh { true })
            assertTrue(refresh.changed)
            assertEquals(revision, refresh.installed.revision)
            assertArrayEquals(next, store.current()?.document)
            return manager.getSource(SOURCE) as ManagedComickSource
        }

        suspend fun worker(manager: SourceManager = this.manager, cached: ComicSource? = null): ComicSource? =
            resolveComickWorkerSource(manager, installed, cached) { error("Unexpected fallback") }

        suspend fun verifyCore(source: ManagedComickSource, suffix: String): List<Any> {
            val result = source.search(QUERY).ok().single()
            assertEquals(BOOK, result.id)
            assertEquals(SOURCE, result.sourceId)
            assertEquals("Search $suffix", result.author)
            val detail = source.getDetail(result.id).ok()
            assertEquals(BOOK, detail.id)
            assertEquals("Owned synopsis $suffix", detail.description)
            val chapterIds = source.getChapters(detail.id).ok().map { it.id }
            val other = "$BOOK\u0001y2//chapter//2//en"
            assertEquals(if (suffix == "green") listOf(other, CHAPTER) else listOf(CHAPTER, other), chapterIds)
            assertEquals(ComicDownloadManager.taskId(savedBook, CHAPTER),
                ComicDownloadManager.taskId(result, chapterIds.single { it == CHAPTER }))
            val pictures = source.getChapterImages(CHAPTER).ok()
            assertEquals(2, pictures.size)
            assertTrue(pictures.all { ManagedPublicTransfer.isRoute(it.toHttpUrl()) })
            val decodedWidths = mutableListOf<Int>()
            for ((index, url) in pictures.withIndex()) {
                val request = Request.Builder().url(url).header("Referer", "https://irrelevant.example.org")
                    .header("Cookie", "fixture=must-not-forward").header("Authorization", "local-fixture-only").build()
                pageLoader.newCall(request).execute().use { reply ->
                    if (index == 1) {
                        assertEquals(403, reply.code)
                        assertNull(reply.header("Set-Cookie"))
                        assertEquals(0, reply.body!!.bytes().size)
                    } else {
                        assertEquals(200, reply.code)
                        assertEquals("image/png", reply.body!!.contentType().toString())
                        val bytes = reply.body!!.bytes()
                        val width = if (suffix == "green") 3 else 2
                        assertArrayEquals(png(width, 2), bytes)
                        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        assertEquals(width, bitmap.width)
                        assertEquals(2, bitmap.height)
                        decodedWidths += bitmap.width
                        bitmap.recycle()
                    }
                }
            }
            return listOf(result.author, detail.description.orEmpty(), chapterIds, decodedWidths)
        }

        suspend fun verifyDiscover(source: ManagedComickSource, suffix: String): List<String> {
            val catalog = source.discoverCatalog(true).ok()
            assertEquals("comick-public-updates", catalog.feeds.single().id)
            assertTrue(catalog.categories.isEmpty())
            assertFalse(catalog.supports(DiscoverDimension.RANKING, DiscoverDimension.RANKING.ranges.first()))
            val page = source.discover(updates.copy(feedId = catalog.feeds.single().id, includeAdult = true)).ok()
            assertTrue(page.hasMore)
            assertEquals(listOf(1), page.entries.map { it.nativeOrder })
            val book = page.entries.single().book
            assertEquals(SOURCE, book.sourceId)
            assertEquals(BOOK, book.id)
            assertEquals("Updates $suffix", book.author)
            assertEquals("Owned synopsis $suffix", source.getDiscoverMetadata(book.id).ok().description)
            val second = source.discover(updates.copy(page = 2, offset = 1)).ok()
            assertFalse(second.hasMore)
            assertEquals("Owned Side Work", second.entries.single().book.title)
            assertFalse(source.discover(updates.copy(page = 21)).ok().supported)
            assertFalse(source.discover(updates.copy(categoryId = "not-supported")).ok().supported)
            return listOf(book.author, second.entries.single().book.author)
        }

        fun png(width: Int, height: Int): ByteArray {
            val png = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff3c6842.toInt()) }
            return ByteArrayOutputStream().use { stream ->
                assertTrue(png.compress(Bitmap.CompressFormat.PNG, 100, stream))
                png.recycle()
                stream.toByteArray()
            }
        }

        private fun respond(r: Request): Response {
            requests += r.url
            assertEquals("GET", r.method)
            assertTrue(r.url.isHttps)
            listOf("Cookie", "Authorization", "Referer").forEach { assertNull(r.header(it)) }
            val path = r.url.encodedPath
            if (r.url.host == "cdn1.comicknew.pictures") {
                if (path == "/owned/refused.png") return make(r, 403, "text/html", "forbidden".toByteArray())
                    .newBuilder().header("Set-Cookie", "outside=denied").build()
                assertTrue(path in setOf("/owned/blue.png", "/owned/green.png"))
                return make(r, 200, "image/png", png(if (path.contains("green")) 3 else 2, 2))
            }
            assertEquals("comick.art", r.url.host)
            val variant = r.url.pathSegments[1]
            assertTrue(variant in setOf("blue", "green"))
            fun work(by: String, slug: String = "owned-work", title: String = "Owned Work", rating: String = "safe") =
                JSONObject().put("id", slug).put("slug", slug).put("title", title).put("content_rating", rating)
                    .put("authors", JSONArray().put(JSONObject().put("name", by)))
                    .put("description", "<p>Owned synopsis $variant</p>")
            val restricted = work("Never select", slug = "synthetic-gated-item", rating = "restricted")
            val result = when (r.url.pathSegments[2]) {
                "search" -> {
                    val key = if (variant == "green") "term" else "q"
                    assertEquals(setOf(key, "page"), r.url.queryParameterNames)
                    assertEquals(QUERY, r.url.queryParameter(key))
                    "search-$variant" to JSONObject().put("data", JSONArray().put(work("Search $variant")).put(restricted))
                }
                "detail" -> {
                    assertEquals("owned-work", r.url.pathSegments.last())
                    "detail-$variant" to work("Detail $variant")
                }
                "chapters" -> {
                    assertEquals("application/json", r.header("Accept"))
                    assertEquals("1", r.url.queryParameter("page"))
                    assertEquals("owned-work", r.url.pathSegments.last())
                    val a = chapter("x1", 1)
                    val b = chapter("y2", 2)
                    val body = JSONObject().put("pagination", JSONObject().put("last_page", 1).put("current_page", 1).put("total", 2))
                        .put("chapters_$variant", if (variant == "green") JSONArray().put(a).put(b) else JSONArray().put(b).put(a))
                    return make(r, 200, "application/json", body.toString().toByteArray())
                }
                "read" -> {
                    if (markup == "http") return make(r, 403, "text/html", "forbidden".toByteArray())
                    assertEquals(listOf("owned-work", "x1-chapter-1-en"), r.url.pathSegments.takeLast(2))
                    fun image(name: String) = JSONObject().put("url", "https://cdn1.comicknew.pictures/owned/$name.png")
                    val page = chapter("x1", 1).put("comic", work("Reader"))
                        .put("pages_$variant", JSONArray().put(image(variant)).put(image("refused")))
                    "reader-$variant" to JSONObject().put("chapter", page)
                        .apply { if (markup == "locked-payload") put("permission_denied", true) }
                }
                "updates" -> {
                    val page = r.url.queryParameter("page")!!.toInt()
                    assertTrue(page in 1..2)
                    val row = if (page == 1) work("Updates $variant") else work("Side $variant", "owned-side", "Owned Side Work")
                    val body = JSONObject().put("updates_$variant", JSONArray().put(row).put(restricted))
                        .put("pagination", JSONObject().put("current_page", page).put("last_page", 2))
                    "updates-$variant" to body
                }
                else -> error("Unrecognized owned path")
            }
            assertEquals("text/html", r.header("Accept"))
            val script = "<script id='" + result.first + "' type='application/json'>" + result.second + "</script>"
            val html = when (markup) {
                "gate" -> "<form id='challenge-form'><h1>Verify you are human</h1></form>$script"
                "hidden" -> "<div style='display:none'>$script</div>"
                else -> script
            }
            return make(r, 200, "text/html", "<!doctype html><html><body>$html</body></html>".toByteArray())
        }

        private fun chapter(key: String, number: Int) = JSONObject().put("hid", key).put("chap", number).put("lang", "en")

        private fun make(r: Request, code: Int, mime: String, bytes: ByteArray): Response =
            Response.Builder().request(r).code(code).message(if (code == 200) "OK" else "Forbidden")
                .protocol(Protocol.HTTP_1_1).body(bytes.toResponseBody(mime.toMediaType())).build()

        fun close() {
            fixtureClient.dispatcher.executorService.shutdown()
            fixtureClient.connectionPool.evictAll()
            pageLoader.dispatcher.executorService.shutdown()
            pageLoader.connectionPool.evictAll()
            android.util.AtomicFile(File(directory, "runtime.json")).delete()
            File(directory, "offline-page.png").delete()
            directory.delete()
        }
    }

    private companion object {
        const val SOURCE = "js_comick"
        const val BOOK = "owned-work//Owned Work"
        const val CHAPTER = "$BOOK\u0001x1//chapter//1//en"
        const val QUERY = "Owned work+A & B"
        fun <T> SourceResult<T>.ok(): T = when (this) {
            is SourceResult.Success -> data
            is SourceResult.Error -> throw AssertionError("Owned ComicK operation failed", exception)
        }
    }
}
