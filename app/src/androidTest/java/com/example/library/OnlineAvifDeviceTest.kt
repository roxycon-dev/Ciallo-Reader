package com.example.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.example.source.SourceResult
import com.example.source.js.ImportedComicSources
import com.example.ui.OnlineComicReaderScreen
import com.example.ui.comic.ComicBgType
import com.example.ui.comic.ComicFit
import com.example.ui.comic.ComicImagePipeline
import com.example.ui.comic.ComicPageAnim
import com.example.ui.comic.ComicPageLoader
import com.example.ui.comic.ComicPageRef
import com.example.ui.comic.ComicReaderConfig
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.comic.ComicSettingsStore
import com.example.ui.comic.comicRemoteCacheKey
import com.example.ui.comicImageLoader
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Issue #23. Use -e issue23Live true with the pinned attachment to exercise the public CDNs. */
class OnlineAvifDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val live = InstrumentationRegistry.getArguments().getString("issue23Live") == "true"
    private val sizes = listOf(640 to 480, 128 to 128, 800 to 1066, 800 to 1067, 1069 to 1500,
        800 to 1067, 2048 to 2048, 1203 to 800, 1204 to 799)
    private val alpha = setOf(2, 3, 4, 5, 7)

    private fun fixture(n: Int) = instrumentation.context.assets.open("issue23/$n.avif").use { it.readBytes() }

    private fun assertPage(n: Int, bitmap: Bitmap) {
        assertEquals("chapter $n", sizes[n - 1], bitmap.width to bitmap.height)
        assertEquals("chapter $n alpha", n in alpha, bitmap.hasAlpha())
        // Exercise the same software Canvas constraint as page effects. Header dimensions
        // alone, a fully transparent bitmap and a uniform placeholder must all fail.
        val frame = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        try {
            Canvas(frame).drawBitmap(bitmap, null, Rect(0, 0, frame.width, frame.height), null)
            val pixels = IntArray(frame.width * frame.height)
            frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
            assertTrue("chapter $n has no visible content", pixels.count { Color.alpha(it) > 128 } > 32)
            assertEquals("chapter $n transparency", n in alpha, pixels.any { Color.alpha(it) == 0 })
            assertTrue("chapter $n is flat", pixels.distinct().size > 16)
        } finally { frame.recycle() }
    }

    @Test fun dav1dAloneDecodesAllChaptersWithoutChangingInput() {
        for (n in 1..9) {
            val bytes = fixture(n)
            val original = bytes.clone()
            assertFalse("chapter $n should bypass device codec", AvifContainer.prefersPlatform(bytes))
            val bitmap = checkNotNull(SoftwareAvifDecoder.decode(bytes, 2800)) { "chapter $n" }
            try { assertPage(n, bitmap) } finally { bitmap.recycle() }
            assertArrayEquals(original, bytes)
        }
    }

    @Test fun scaledAlphaAndRawLocalPagesUseTheSameDecoder() = runBlocking<Unit> {
        val scaled = checkNotNull(ImageBytes.decodeAvifBitmap(fixture(7), maxEdge = 257))
        try {
            assertEquals(257 to 257, scaled.width to scaled.height)
            assertEquals(0, Color.alpha(scaled.getPixel(0, 0)))
            // Resampling the alpha plane can round an opaque area down by one.
            assertTrue(Color.alpha(scaled.getPixel(128, 128)) in 254..255)
        } finally { scaled.recycle() }
        val file = File.createTempFile("issue23", ".jpg", context.cacheDir)
        val reader = ComicPageLoader(context)
        try {
            file.writeBytes(fixture(4))
            val page = ComicPageRef.Local("issue23-local", file.absolutePath)
            val result = reader.loadForDisplay(page, page.id, ComicImagePipeline.Geometry(),
                ComicImagePipeline.Toning(), visible = true)
            assertPage(4, result.bitmap)
        } finally {
            reader.shutdown()
            file.delete()
        }
    }

    @Test fun aTruncatedAvifIsNotAReadablePageOrAPermanentCacheHit() = runBlocking<Unit> {
        val bytes = fixture(4).copyOf(512)
        assertTrue(ImageBytes.isAvif(bytes))
        assertFalse(ImageBytes.decodeOk(bytes))
        val http = comicImageLoader(context)
        val reader = ComicPageLoader(context, http)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "image/avif").setBody(Buffer().write(bytes)))
            server.serve(4)
            val page = ComicPageRef.Remote("issue23-retry", server.url("/retry.jpg").toString())
            val key = comicRemoteCacheKey(page.url, page.headers)
            suspend fun display() = reader.loadForDisplay(page, key, ComicImagePipeline.Geometry(),
                ComicImagePipeline.Toning(), visible = true)
            try {
                try {
                    display()
                    fail("Truncated AV1 payload accepted")
                } catch (_: java.io.IOException) {
                    assertNull(http.diskCache?.openSnapshot(key))
                }
                assertPage(4, display().bitmap)
                assertEquals(2, server.requestCount)
            } finally {
                reader.shutdown()
                http.diskCache?.remove(key)
            }
        }
    }

    private suspend fun demoPages(): List<ComicPageRef.Remote> {
        val demo = File(context.filesDir, "issue23/avif-demo.js").readBytes()
        assertEquals("Unexpected issue attachment", "152bfe6462c60231fce74d70f84be6e1909653439fd478b3f8f50c783511106c",
            com.example.download.downloadSha256(demo))
        val source = ImportedComicSources.inspectScript(context, demo.decodeToString()).source(context)
        fun <T> value(result: SourceResult<T>) = when (result) {
            is SourceResult.Success -> result.data
            is SourceResult.Error -> throw result.exception
        }
        val book = value(source.search("AVIF")).single()
        val chapters = value(source.getChapters(book.id))
        assertEquals(9, chapters.size)
        return (1..9).map { n ->
            val chapter = chapters.single { it.id == book.id + "\u0001$n" }
            val urls = value(source.getChapterImages(chapter.id))
            val url = urls.single()
            val headers = source.getChapterImageHeaders(chapter.id, urls).getValue(url)
            assertTrue(ImportedComicSources.MEDIA_SCOPE_HEADER in headers)
            ComicPageRef.Remote(chapter.id, url, headers)
        }
    }

    private suspend fun pages(server: MockWebServer?) = if (server == null) demoPages() else (1..9).map { n ->
        // The Cloudinary pages are AVIF despite their .jpg suffix.
        ComicPageRef.Remote("issue23-$n", server.url("/$n/sample.jpg").toString())
    }

    private fun MockWebServer.serve(n: Int) {
        enqueue(MockResponse().setHeader("Content-Type", "image/avif").setBody(Buffer().write(fixture(n))))
    }

    @Test fun visiblePagesSurviveColdRequestsDiskHitsAndOldRawCacheEntries() = runBlocking<Unit> {
        val http = comicImageLoader(context)
        val disk = checkNotNull(http.diskCache)
        val reader = ComicPageLoader(context, http)
        val server = if (live) null else MockWebServer().apply { start() }
        val keys = mutableListOf<String>()
        try {
            pages(server).forEachIndexed { index, page ->
                val n = index + 1
                val key = comicRemoteCacheKey(page.url, page.headers)
                keys += key
                disk.remove(key)
                server?.serve(n)
                suspend fun display() {
                    http.memoryCache?.clear()
                    reader.clearProcessedCache()
                    val result = reader.loadForDisplay(page, key, ComicImagePipeline.Geometry(),
                        ComicImagePipeline.Toning(), visible = true)
                    assertNull(result.error)
                    assertPage(n, result.bitmap)
                }
                display()
                checkNotNull(disk.openSnapshot(key)).use {
                    val bytes = it.data.toFile().readBytes()
                    assertEquals(if (n in alpha) "image/png" else "image/jpeg", ImageBytes.detectMimeType(bytes))
                }
                display()
                if (server != null) {
                    // 2.0.8.3 could leave raw AVIF behind when both platform allocators failed.
                    val editor = checkNotNull(disk.openEditor(key))
                    editor.data.toFile().writeBytes(fixture(n))
                    editor.commit()
                    display()
                    assertEquals("chapter $n fetched again", n, server.requestCount)
                }
                Log.i("Issue23", "chapter=$n live=$live size=" + sizes[index] + " display and cache OK")
            }
        } finally {
            reader.shutdown()
            keys.forEach { disk.remove(it) }
            server?.shutdown()
        }
    }

    @Test fun onlineReaderDrawsEveryChapter() = runBlocking<Unit> {
        val server = if (live) null else MockWebServer().apply { start() }
        val http = comicImageLoader(context)
        val disk = checkNotNull(http.diskCache)
        val book = "issue23-" + System.nanoTime()
        val settings = ComicSettingsStore(context)
        settings.saveBookConfig(book, ComicReaderConfig(fit = ComicFit.FIT_PAGE, bgType = ComicBgType.BLACK,
            pageAnim = ComicPageAnim.NONE, imagePreloadCount = 0))
        try {
            val chapters = pages(server)
            val chapter = mutableIntStateOf(-1)
            ActivityScenario.launch(ComicReaderTestActivity::class.java).use { screen ->
                screen.onActivity { activity -> activity.setContent { MaterialTheme {
                    val index = chapter.intValue
                    chapters.getOrNull(index)?.let { page ->
                        OnlineComicReaderScreen("AVIF " + (index + 1), listOf(page.url), loading = false, error = null,
                            imageHeaders = mapOf(page.url to page.headers), currentChapterIndex = index,
                            bookKey = book, onBack = {}, onRetry = {})
                    }
                } } }
                chapters.forEachIndexed { index, page ->
                    val n = index + 1
                    val key = comicRemoteCacheKey(page.url, page.headers)
                    disk.remove(key)
                    http.memoryCache?.clear()
                    server?.serve(n)
                    try {
                        instrumentation.runOnMainSync { chapter.intValue = index }
                        awaitArtwork(n, visible = true) { disk.openSnapshot(key)?.use { true } == true }
                        Log.i("Issue23", "chapter=$n live=$live screen OK")
                    } finally {
                        instrumentation.runOnMainSync { chapter.intValue = -1 }
                        disk.remove(key)
                    }
                    // Chapters 3 and 4 use the same artwork. Observe its disappearance
                    // before moving on so a stale frame cannot satisfy the next check.
                    awaitArtwork(n, visible = false)
                }
            }
            if (server != null) assertEquals(9, server.requestCount)
        } finally {
            settings.clearBookConfig(book)
            server?.shutdown()
        }
    }

    private fun awaitArtwork(n: Int, visible: Boolean, ready: () -> Boolean = { true }) {
        val until = SystemClock.uptimeMillis() + if (live && visible) 60_000 else 12_000
        while (SystemClock.uptimeMillis() < until) {
            SystemClock.sleep(120)
            if (!ready()) continue
            val shot = instrumentation.uiAutomation.takeScreenshot() ?: continue
            try {
                if (containsArtwork(shot, n) != visible) continue
                if (visible && InstrumentationRegistry.getArguments().getString("issue23Screenshots") == "true") {
                    File(context.cacheDir, "issue23-$n.png").outputStream().use {
                        shot.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
                return
            } finally { shot.recycle() }
        }
        fail("Timed out waiting for chapter $n artwork, visible=$visible")
    }

    // Sample inside the page, clear of both toolbars. A spinner, a monochrome
    // placeholder or the reader's error text cannot produce the fixture's colors.
    private fun containsArtwork(shot: Bitmap, n: Int): Boolean {
        var matches = 0
        for (y in 50..150) for (x in 10..190) {
            val pixel = shot.getPixel(x * shot.width / 200, y * shot.height / 200)
            val r = Color.red(pixel)
            val g = Color.green(pixel)
            val b = Color.blue(pixel)
            val hit = when {
                n == 2 || n == 7 -> r > 210 && g > 180 && r - b > 45 // yellow flower center
                n == 8 || n == 9 -> b > 105 && b - r > 40 && g > r // blue background
                live && n in alpha -> r > 200 && b > 145 && r - g > 35 // pink highlights
                else -> r > 190 && g < 85 && b < 120
            }
            if (hit) matches++
        }
        return matches > 20
    }
}
