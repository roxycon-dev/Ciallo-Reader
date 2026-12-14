package com.example.library

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.AppDatabase
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.source.SourceResult
import com.example.source.js.JsComicSource
import com.example.ui.comic.ComicImagePipeline
import com.example.ui.comic.ComicPageLoader
import com.example.ui.comic.ComicPageRef
import com.example.ui.comicImageLoader
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.UUID
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

/** Run the same caseId with offlineOnly=true in a fresh, disconnected emulator process.
 * All pages are generated locally. No credentials or real chapters are required.
 */
class ComicSourceRoundTripDeviceTest {
    private val colors = listOf(Color.RED, Color.GREEN, Color.BLUE)
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    @Test fun fromSearchAndDiscoverThroughRetryToOfflineReader() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val caseId = args.getString("caseId") ?: UUID.randomUUID().toString()
        require(caseId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        val key = "roundtrip_$caseId"
        val sourceId = "js_$key"
        val database = AppDatabase.getDatabase(app)
        val dao = database.bookDao()
        if (args.getString("offlineOnly") != "true") {
            assertTrue("Use a fresh caseId", dao.downloadedComicChapters(sourceId, caseId).isEmpty())
            FixtureServer().use { pages ->
                val port = pages.port
                val script = """
                    class LocalRoundTrip extends ComicSource {
                        name = "Round Trip"; key = "$key"; version = "1.0.0";
                        entry = {id: "$caseId", title: "Three colours"};
                        search = {load: async q => ({comics: q === "Three" ? [this.entry] : []})};
                        explore = ["热门榜", "编辑推荐"].map(title => ({
                            title, type: "multiPageComicList",
                            load: async page => ({comics: page === 1 ? [this.entry] : [], maxPage: 1})
                        }));
                        comic = {
                            loadInfo: async id => ({title: this.entry.title, chapters: {one: "Chapter 1"}}),
                            loadEp: async (id, ep) => ({images: [1,2,3].map(n => "http://127.0.0.1:$port/" + n + ".png")}),
                            onImageLoad: (url, id, ep) => ({headers: {"X-Ciallo-Fixture": ep}})
                        };
                    }
                """.trimIndent()
                val site = JsComicSource(app, key, "Round Trip", "1", script)
                var last: LibraryUiState.AggregateGroup? = null
                ComicAggregateSearch().search(listOf(site), "Three", { emptyList() }) { last = it }
                val group = checkNotNull(last)
                assertFalse(group.loading)
                assertNull(group.error)
                val book = group.books.single()
                assertEquals(sourceId, book.sourceId)
                assertEquals(caseId, book.id)
                val feeds = site.discoverCatalog().value().feeds
                for (label in listOf("热门榜", "编辑推荐")) {
                    val feed = feeds.first { it.label == label }
                    val found = site.discover(DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = feed.id))
                        .value().entries.single().book
                    assertEquals(book.sourceId to book.id, found.sourceId to found.id)
                }
                val catalog = site.getChapters(book.id).value()
                val chapter = catalog.single()
                val batch = ComicChapterPrefetch(this) { _, _ -> }.load(site, book.id, chapter).value()
                assertEquals(3, batch.urls.size)
                val online = ComicPageLoader(app, comicImageLoader(app))
                try {
                    val url = batch.urls.first()
                    val headers = batch.headers.getValue(url)
                    assertEquals("one", headers["X-Ciallo-Fixture"])
                    val first = online.load(ComicPageRef.Remote("web:$caseId", url, headers), "web:$caseId",
                        ComicImagePipeline.Geometry(), ComicImagePipeline.Toning()).bitmap
                    assertColour(first, colors.first())
                } finally {
                    online.shutdown()
                }

                val id = ComicDownloadManager.taskId(book, chapter.id)
                suspend fun download(): ComicDownloadTask {
                    val old = ComicDownloadManager.tasks.value[id]
                    ComicDownloadManager.start(app, database, book, chapter, site, catalog)
                    return withTimeout(60_000) {
                        ComicDownloadManager.tasks.first { row ->
                            val next = row[id]
                            next != null && next !== old && next.status != ComicDownloadStatus.DOWNLOADING
                        }.getValue(id)
                    }
                }
                val rejected = download()
                assertEquals(rejected.error, ComicDownloadStatus.FAILED, rejected.status)
                assertTrue(dao.downloadedComicChapters(sourceId, book.id).isEmpty())
                assertTrue("The corrupt middle page must be retried", pages.hits.get(1) >= 2)
                val before = (0..2).map { pages.hits.get(it) }
                pages.damaged = false
                val done = download()
                assertEquals(done.error, ComicDownloadStatus.SUCCESS, done.status)
                assertEquals(before[0], pages.hits.get(0))
                assertTrue(pages.hits.get(1) > before[1])
                assertEquals(before[2], pages.hits.get(2))
                Log.i("ComicRoundTrip", "QuickJS search, two Discover feeds, online image, reject + resume: OK")
            }
        }
        // The server has closed. The second invocation never creates a source, socket or remote loader.
        val saved = dao.downloadedComicChapters(sourceId, caseId).single()
        assertTrue(saved.isComic)
        val pages = dao.getChaptersListForBook(saved.id)
        assertEquals(colors.size, pages.size)
        val offline = ComicPageLoader(app)
        try {
            pages.forEachIndexed { index, page ->
                val local = File(page.content)
                assertTrue(local.isFile && local.parentFile?.canonicalPath == File(saved.filePath).canonicalPath)
                val id = "local:$caseId:$index"
                val bitmap = offline.load(ComicPageRef.Local(id, page.content), id,
                    ComicImagePipeline.Geometry(), ComicImagePipeline.Toning()).bitmap
                assertColour(bitmap, colors[index])
            }
        } finally { offline.shutdown() }
        Log.i("ComicRoundTrip", "Room bookshelf and three offline colours: OK")
        Unit
    }

    private fun assertColour(bitmap: Bitmap, expected: Int) {
        val actual = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        assertTrue(abs(Color.red(actual) - Color.red(expected)) < 16 &&
            abs(Color.green(actual) - Color.green(expected)) < 16 &&
            abs(Color.blue(actual) - Color.blue(expected)) < 16)
    }

    private fun <T> SourceResult<T>.value(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw exception
    }

    private inner class FixtureServer : Closeable {
        val hits = AtomicIntegerArray(3)
        @Volatile var damaged = true
        private val images = colors.map { colour ->
            val bmp = Bitmap.createBitmap(96, 144, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
            val bytes = ByteArrayOutputStream()
            check(bmp.compress(Bitmap.CompressFormat.PNG, 100, bytes))
            bmp.recycle()
            bytes.toByteArray()
        }
        private val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port get() = server.localPort
        private val worker = thread(isDaemon = true, name = "comic-fixture") {
            try {
                while (!server.isClosed) server.accept().use { socket ->
                    socket.soTimeout = 10_000
                    val input = socket.getInputStream().bufferedReader()
                    val path = input.readLine()?.split(" ")?.getOrNull(1) ?: return@use
                    val headers = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    val page = (1..3).firstOrNull { path == "/$it.png" } ?: return@use
                    val valid = headers.any { it.equals("X-Ciallo-Fixture: one", ignoreCase = true) }
                    val body = if (valid) {
                        hits.incrementAndGet(page - 1)
                        val bytes = images[page - 1]
                        if (damaged && page == 2) bytes.copyOf(40) else bytes
                    } else byteArrayOf()
                    val status = if (valid) "200 OK" else "400 Missing Header"
                    val response = "HTTP/1.1 $status\r\nContent-Type: image/png\r\n" +
                        "Connection: close\r\nContent-Length: " + body.size + "\r\n\r\n"
                    socket.getOutputStream().apply { write(response.toByteArray()); write(body); flush() }
                }
            } catch (e: SocketException) {
                if (!server.isClosed) throw e
            }
        }
        override fun close() {
            server.close()
            worker.join(3_000)
        }
    }
}
