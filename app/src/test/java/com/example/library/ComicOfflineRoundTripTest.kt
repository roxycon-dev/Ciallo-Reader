package com.example.library

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.BookRepository
import com.example.data.Chapter
import com.example.download.downloadSha256
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.ui.ComicReaderScreen
import com.example.ui.OnlineComicReaderScreen
import com.example.ui.comic.*
import com.example.ui.comicImageLoader
import com.example.ui.shelf.downloadedComicShelfEntries
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.concurrent.thread

/** Original solid-colour pages only. No source is installed and the HTTP origin is loopback.
 * Robolectric embeds the test method name in every path. Keep these short so Windows' native
 * SQLite and image codecs can open the actual 64-character hashed download directories. */
@OptIn(ExperimentalSharedTransitionApi::class, coil.annotation.ExperimentalCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ComicOfflineRoundTripTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val key = UUID.randomUUID().toString()
    private val book = SearchBook(key, "missing-$key", "合成色卡", "本地测试", format = "comic")
    private val chapter = ComicChapter("ch1", "第一话", "第一卷")
    private val dbName = "rt.db"
    // Use the same source-qualified directory names, under a short test-owned parent.
    // The platform temporary folder includes the entire test name on Robolectric/Windows.
    private val hostRoot by lazy { java.nio.file.Files.createTempDirectory("cr").toFile() }
    private fun directory(source: SearchBook, issue: ComicChapter): File =
        File(hostRoot, ComicDownloadManager.directoryName(ComicDownloadManager.taskId(source, issue.id)))
    private val dir get() = directory(book, chapter)
    private val covers = mutableListOf<File>()
    private val scratch get() = File(context.cacheDir, key).apply { mkdirs() }

    @After fun cleanup() {
        context.deleteDatabase(dbName)
        covers.forEach { it.delete() }
        hostRoot.deleteRecursively()
        scratch.deleteRecursively()
    }

    private fun image(color: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG, height: Int = 192): ByteArray {
        val bitmap = Bitmap.createBitmap(128, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return try {
            ByteArrayOutputStream().also { check(bitmap.compress(format, 95, it)) }.toByteArray()
        } finally { bitmap.recycle() }
    }

    /** Leave the main looper free for image loading and Room notifications. */
    private fun <T> io(block: suspend () -> T): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val task = scope.async { block() }
        try {
            compose.waitUntil(30_000) {
                shadowOf(Looper.getMainLooper()).idle()
                task.isCompleted
            }
            return runBlocking { task.await() }
        } finally { scope.cancel() }
    }

    private suspend fun <T> database(block: suspend (AppDatabase) -> T): T {
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).build()
        return try { block(db) } finally { db.close() }
    }

    private suspend fun download(
        db: AppDatabase, pages: List<String>, headers: Map<String, Map<String, String>> = emptyMap(),
        progress: (Float) -> Unit = {}, resolve: (suspend (String) -> String?)? = null,
    ): Result<Book> = ComicLocalImporter.importChapter(
        context, db.bookDao(), book, chapter, pages, headers = headers,
        targetDir = dir, catalogIndex = 0, onProgress = progress, resolveImage = resolve,
    ).onSuccess { covers.add(File(requireNotNull(it.coverUri))) }

    private fun Result<Book>.verified(): Book = getOrElse { failure ->
        val logs = ShadowLog.getLogsForTag("ComicDownload").toList().takeLast(12).joinToString { it.msg.orEmpty() }
        throw AssertionError("Import failed: dirLength=${dir.absolutePath.length}, " +
            "exists=${dir.isDirectory}, space=${dir.usableSpace}, logs=$logs", failure)
    }

    private class Origin(images: List<ByteArray>, selectByHeader: Boolean = false) : Closeable {
        private val server = ServerSocket(0, 12, InetAddress.getByName("127.0.0.1"))
        val urls = images.indices.map { "http://127.0.0.1:${server.localPort}/$it.php?fixture=swatch" }
        val headers = urls.mapIndexed { i, url -> url to mapOf("X-Swatch" to i.toString()) }.toMap()
        val calls = AtomicIntegerArray(images.size)
        val payload = AtomicReferenceArray(images.toTypedArray())
        private val worker = thread(isDaemon = true, name = "original-colour-pages") {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                try {
                    socket.use {
                        it.soTimeout = 5_000
                        val input = it.getInputStream().bufferedReader()
                        val request = generateSequence { input.readLine() }.takeWhile(String::isNotEmpty).toList()
                        val selected = if (selectByHeader) {
                            request.firstOrNull { line -> line.startsWith("X-Swatch:", ignoreCase = true) }
                                ?.substringAfter(':')?.trim()
                        } else request.firstOrNull()?.substringAfter(" /")?.substringBefore(".php")
                        val i = selected?.toIntOrNull()?.takeIf { index -> index in urls.indices } ?: return@use
                        val correct = request.any { line -> line.equals("X-Swatch: $i", ignoreCase = true) }
                        val bytes = if (correct) payload[i] else byteArrayOf()
                        calls.incrementAndGet(i)
                        val head = "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nCache-Control: no-store\r\n" +
                            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        it.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
                    }
                } catch (_: IOException) {
                    // The reader may cancel an adjacent preview when it leaves composition.
                }
            }
        }
        override fun close() { server.close(); worker.join(5_000); check(!worker.isAlive) }
    }

    /** Draw the actual reader surface; a page-number callback alone can also fire on an error. */
    private fun awaitPage(expected: Int, details: () -> String = { "" }) {
        val view = compose.activity.window.decorView
        compose.waitUntil(10_000) { view.width > 0 && view.height > 0 }
        val frame = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var pixel = Color.BLACK
        try {
            val canvas = Canvas(frame)
            compose.waitUntil(20_000) {
                shadowOf(Looper.getMainLooper()).idle()
                frame.eraseColor(Color.BLACK)
                view.draw(canvas)
                pixel = frame.getPixel(frame.width / 2, frame.height / 2)
                listOf(0, 8, 16).all { shift ->
                    kotlin.math.abs(((pixel ushr shift) and 255) - ((expected ushr shift) and 255)) < 48
                }
            }
        } catch (t: Throwable) {
            val tree = runCatching { compose.onRoot(useUnmergedTree = true).printToString().take(1600) }.getOrNull()
            throw AssertionError("Reader expected ${Integer.toHexString(expected)}, got ${Integer.toHexString(pixel)}; " +
                "${details()}; $tree", t)
        } finally { frame.recycle() }
    }

    // online page then downloaded shelf reopens and turns pages after origin and room close.
    @Test fun read() {
        val colours = listOf(Color.RED, Color.GREEN, Color.BLUE)
        val bytes = colours.map { image(it) }
        val config = ComicReaderConfig(direction = ComicDirection.LTR, fit = ComicFit.FIT_PAGE,
            pageAnim = ComicPageAnim.NONE, imagePreloadCount = 0, gestureEdgeSwipe = false)
        val onlineKey = "online_$key"
        ComicSettingsStore(context).saveBookConfig(onlineKey, config)
        var showOnline by mutableStateOf(true)
        var local by mutableStateOf<Pair<Book, List<Chapter>>?>(null)
        var lastPosition = -1
        Origin(bytes).use { origin ->
            compose.setContent {
                MaterialTheme {
                    if (showOnline) {
                        OnlineComicReaderScreen(chapter.title, origin.urls, loading = false, error = null,
                            imageHeaders = origin.headers, bookKey = onlineKey, onBack = {}, onRetry = {})
                    } else local?.let { (selected, pages) ->
                        ComicReaderScreen(selected, pages, onBack = {}, onRecordTime = {},
                            onUpdateProgress = { _, index, _, _ -> lastPosition = index })
                    }
                }
            }
            awaitPage(Color.RED) {
                "requests=${origin.calls}, transfer=${ComicTransfers.state(origin.urls.first()).value}"
            }
            compose.runOnIdle { showOnline = false }
            compose.waitForIdle()
            val before = origin.calls[0]
            assertTrue(before > 0)
            io {
                database { db ->
                    val saved = download(db, origin.urls, origin.headers).verified()
                    assertEquals(3, saved.totalChapters)
                    assertEquals(chapter.id, saved.comicChapterId)
                    db.bookDao().updateProgress(saved.id, 1, 0, false, saved.addedTime + 1)
                }
            }
            assertTrue(origin.calls[0] > before)
            val loader = comicImageLoader(context)
            origin.urls.forEach { url ->
                val entry = comicRemoteCacheKey(url, origin.headers.getValue(url))
                loader.diskCache?.remove(entry)
            }
            loader.memoryCache?.clear()
        }

        // No source or network, no live database, no in-memory reader. Start from shelf data only.
        val restored = io {
            database { db ->
                val repository = BookRepository(context, db.bookDao(), db)
                val shelf = downloadedComicShelfEntries(repository.allBooks.first()).single()
                val selected = shelf.readingTarget(byNumber = false)
                assertEquals(book.sourceId, selected.sourceId)
                assertEquals(1, selected.currentChapterIndex)
                val pages = repository.getChaptersForBook(selected.id).first()
                assertEquals(listOf(0, 1, 2), pages.map { it.chapterOrder })
                pages.forEachIndexed { i, row ->
                    val page = File(row.content)
                    assertEquals(dir.canonicalFile, page.parentFile?.canonicalFile)
                    assertEquals("png", page.extension)
                    assertArrayEquals(bytes[i], page.readBytes())
                }
                selected to pages
            }
        }
        ComicSettingsStore(context).saveBookConfig("local_${restored.first.id}", config)
        compose.runOnIdle { local = restored }
        awaitPage(Color.GREEN)
        compose.runOnIdle { assertEquals(1, lastPosition) }
        // A tap while the reader controls are open dismisses them; it must not turn the page.
        compose.onRoot().performTouchInput { click(Offset(width * .86f, height * .5f)) }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        awaitPage(Color.GREEN)
        compose.runOnIdle { assertEquals(1, lastPosition) }
        compose.onRoot().performTouchInput {
            advanceEventTime(600) // outside the double-tap zoom window
            click(Offset(width * .86f, height * .5f))
        }
        awaitPage(Color.BLUE)
        compose.runOnIdle { assertEquals(2, lastPosition) }
        compose.runOnIdle { local = null }
        compose.waitForIdle()
    }

    // truncated http page does not register and only corrupt legacy slot is refetched.
    @Test fun redo() {
        val red = image(Color.RED) + "appended metadata".toByteArray()
        val blue = image(Color.BLUE)
        val truncated = blue.copyOf(blue.size * 2 / 3)
        val header = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(truncated, 0, truncated.size, header)
        assertEquals("the old bounds-only check passes this damaged response", 128, header.outWidth)
        Origin(listOf(red, truncated)).use { origin ->
            io {
                database { db ->
                    val progress = mutableListOf<Float>()
                    val failed = download(db, origin.urls, origin.headers, progress = { progress.add(it) })
                    assertTrue(failed.isFailure)
                    assertEquals(0, db.bookDao().getBooksCount())
                    assertEquals(listOf(.5f), progress)
                    assertEquals(1, origin.calls[0])
                    assertEquals(2, origin.calls[1])
                    assertFalse(File(dir, "page_2.url").exists())
                    assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".part") })
                }
                // Simulate an old version's partial cache: matching URL, image header but no pixels.
                File(dir, "img_0002.png").writeBytes(truncated)
                File(dir, "page_2.url").writeText(downloadSha256(origin.urls[1].toByteArray()))
                File(dir, "img_0002.png.part").writeBytes(red)
                origin.payload.set(1, blue)
                database { db ->
                    val saved = download(db, origin.urls, origin.headers).verified()
                    assertEquals(1, origin.calls[0])
                    assertEquals(3, origin.calls[1])
                    val stored = db.bookDao().getChaptersListForBook(saved.id)
                    assertEquals(2, stored.size)
                    assertArrayEquals(red, File(stored[0].content).readBytes())
                    assertArrayEquals(blue, File(stored[1].content).readBytes())
                }
            }
        }
    }

    // damaged resolver file cannot replace an earlier usable page or its stamp.
    @Test fun swap() {
        val original = image(Color.RED)
        val newImage = image(Color.BLUE, Bitmap.CompressFormat.JPEG)
        val source = File(scratch, "resolved.bin").apply { writeBytes(newImage.copyOf(newImage.size - 2)) }
        dir.mkdirs()
        val previous = File(dir, "img_0001.jpg").apply { writeBytes(original) }
        val stamp = File(dir, "page_1.url").apply { writeText(downloadSha256("before".toByteArray())) }
        val expectedStamp = stamp.readText()
        io {
            database { db ->
                val result = download(db, listOf("after")) { source.toURI().toString() }
                assertTrue(result.isFailure)
                assertEquals(0, db.bookDao().getBooksCount())
                assertArrayEquals(original, previous.readBytes())
                assertEquals(expectedStamp, stamp.readText())
                assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".part") })
                val repaired = newImage + byteArrayOf(3, 4, 5, 6)
                source.writeBytes(repaired)
                val saved = download(db, listOf("after")) { source.toURI().toString() }.verified()
                source.delete()
                val stored = db.bookDao().getChaptersListForBook(saved.id).single()
                assertArrayEquals(repaired, File(stored.content).readBytes())
                assertEquals(downloadSha256("after".toByteArray()), stamp.readText())
            }
        }
    }

    // real pixels with opaque names and different formats remain readable from private copies.
    @Test fun mime() {
        val gif = "GIF89a".toByteArray() + byteArrayOf(
            1, 0, 1, 0, -128, 0, 0, 0, 0, 0, -1, -1, -1, 44, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 68, 1, 0, 59
        )
        val bytes = listOf(image(Color.MAGENTA, height = 4096), image(Color.YELLOW, Bitmap.CompressFormat.JPEG),
            image(Color.GREEN, Bitmap.CompressFormat.WEBP_LOSSLESS), gif)
        val inputs = bytes.mapIndexed { i, data -> File(scratch, "$i.dat").apply { writeBytes(data) } }
        val saved = io { database { db -> download(db, inputs.map { it.toURI().toString() }).verified() } }
        inputs.forEach { it.delete() }
        val pages = io { database { db -> db.bookDao().getChaptersListForBook(saved.id) } }
        assertEquals(listOf("png", "jpg", "webp", "gif"), pages.map { File(it.content).extension })
        io {
            val reader = ComicPageLoader(context)
            try {
                pages.forEachIndexed { i, row ->
                    assertArrayEquals(bytes[i], File(row.content).readBytes())
                    val ref = ComicPageRef.Local("b${row.bookId}_c${row.id}", row.content)
                    val result = reader.loadForDisplay(ref, ref.id, ComicImagePipeline.Geometry(),
                        ComicImagePipeline.Toning(), visible = true)
                    assertNull(result.error)
                    assertTrue(result.bitmap.width > 0 && result.bitmap.height > 0)
                    if (i == 0) assertTrue(result.bitmap.height <= ComicPageLoader.DECODE_MAX_EDGE)
                }
            } finally { reader.shutdown() }
        }
    }

    // a success status cannot publish html or damaged png or webp with valid length.
    @Test fun bad() {
        val badCrc = image(Color.BLUE).apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        val badSize = image(Color.GREEN, Bitmap.CompressFormat.WEBP_LOSSLESS).apply { this[7] = 1 }
        val payloads = listOf("<html>not an image</html>".toByteArray(), badCrc, badSize)
        Origin(payloads).use { origin ->
            io {
                database { db ->
                    val failed = download(db, origin.urls, origin.headers)
                    assertTrue(failed.isFailure)
                    assertEquals(0, db.bookDao().getBooksCount())
                    assertTrue(dir.listFiles().orEmpty().isEmpty())
                    payloads.indices.forEach { assertEquals(2, origin.calls[it]) }
                }
            }
        }
    }

    // same url and chapter names across volumes and sources use their own headers and copies.
    @Test fun keys() {
        val sibling = book.copy(sourceId = "other-$key")
        val second = chapter.copy(id = "ch2", volume = "第二卷")
        val cases = listOf(book to chapter, book to second, sibling to chapter)
        val directories = cases.map { (source, issue) ->
            directory(source, issue)
        }
        assertEquals(3, directories.map { it.canonicalFile }.distinct().size)
        val bytes = listOf(image(Color.RED), image(Color.GREEN), image(Color.BLUE))
        try {
            Origin(bytes, selectByHeader = true).use { origin ->
                val url = origin.urls.first()
                io {
                    database { db ->
                        cases.forEachIndexed { i, (source, issue) ->
                            val saved = ComicLocalImporter.importChapter(
                                context, db.bookDao(), source, issue, listOf(url),
                                headers = mapOf(url to mapOf("X-Swatch" to i.toString())),
                                targetDir = directories[i], onProgress = {}, catalogIndex = i,
                            ).verified()
                            covers.add(File(requireNotNull(saved.coverUri)))
                            assertEquals(1, origin.calls[i])
                        }
                    }
                }
            }
            io {
                database { db ->
                    val shelf = downloadedComicShelfEntries(db.bookDao().getAllBooksSync())
                    assertEquals(2, shelf.size)
                    cases.forEachIndexed { i, (source, issue) ->
                        val group = shelf.single { it.key.sourceId == source.sourceId }
                        val copy = group.chapters.single { it.comicChapterId == issue.id }
                        val row = db.bookDao().getChaptersListForBook(copy.id).single()
                        assertArrayEquals(bytes[i], File(row.content).readBytes())
                    }
                }
            }
        } finally { directories.forEach { it.deleteRecursively() } }
    }

    // Exercise publication directly so host I/O failures report their original exception.
    @Test fun move() {
        check(dir.mkdirs() || dir.isDirectory)
        val stamp = File(dir, "page_1.url")
        val identity = downloadSha256("one".toByteArray())
        val slot = ComicDownloadPage(dir, "img_0001.", stamp, identity, emptyList())
        val source = image(Color.RED)
        val interrupted = runCatching {
            slot.save(source.size.toLong()) {
                it.write(source, 0, source.size / 2)
                throw IOException("synthetic interruption")
            }
        }
        assertEquals("synthetic interruption", interrupted.exceptionOrNull()?.message)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        val stored = slot.save(source.size.toLong()) { it.write(source) }
        assertArrayEquals(source, stored.readBytes())
        assertEquals(identity, stamp.readText())
        assertEquals(setOf(stored, stamp), dir.listFiles().orEmpty().toSet())
    }
}
