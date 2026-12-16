package com.example.ui.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.data.Book
import com.example.data.CoverInfo
import com.example.data.CoverTarget
import com.example.data.favorite.FavoriteEntity
import com.example.i18n.tr
import com.example.source.BookSource
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.NovelChapterBlock
import com.example.source.NovelChapterContent
import com.example.source.SourceCapabilities
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.source.impl.MockBookSource
import com.example.ui.OnlineComicReaderScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The only server here is a loopback fixture returning a single original green page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-420dpi")
class OnlineCoverArtworkTest {
    @get:Rule val ui = createAndroidComposeRule<ComicReaderTestActivity>()
    private val info = CoverInfo(CoverTarget.Favorite(FavoriteEntity("ink", "work-7", "青绿")), emptyList())
    private val sources = SourceManager()

    private class Pages(
        context: Context, val base: String,
        override val capabilities: SourceCapabilities = SourceCapabilities(supportComic = true),
        override val supportsInlineArtwork: Boolean = false,
    ) : ComicSource, BookSource by MockBookSource(context) {
        override val id = "ink"
        var loggedIn = false
        var resolveToFile = false
        val catalogs = AtomicInteger()
        val pages = AtomicInteger()
        val resolves = AtomicInteger()
        override suspend fun isLoggedIn() = loggedIn
        override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> {
            assertEquals("work-7", bookId)
            catalogs.incrementAndGet()
            return SourceResult.Success(listOf(
                ComicChapter("ext", "External", external = true),
                ComicChapter("late", "Later", order = 2f),
                ComicChapter("early", "First", order = 1f),
                ComicChapter("early", "Duplicate", order = 1f),
                ComicChapter("external-address", "Web", externalUrl = "$base/web"),
            ))
        }
        override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> {
            assertTrue(capabilities.supportComic)
            assertEquals("early", chapterId)
            pages.incrementAndGet()
            return SourceResult.Success(listOf("file:///untrusted.png", "$base/source", "content://other/doc"))
        }
        override suspend fun getChapterImageHeaders(chapterId: String, urls: List<String>): Map<String, Map<String, String>> {
            assertEquals(listOf("$base/source"), urls)
            return urls.associateWith { mapOf("Referer" to "$base/book") }
        }
        override suspend fun resolveChapterImage(url: String): String {
            resolves.incrementAndGet()
            assertEquals("$base/source", url)
            return if (resolveToFile) "file:///untrusted.png" else "$base/art"
        }
        override suspend fun getResolvedHeaders(url: String) = mapOf("X-Page" to "test")
        override suspend fun getChapterContent(chapterId: String): SourceResult<NovelChapterContent> {
            assertTrue(supportsInlineArtwork)
            assertEquals("early", chapterId)
            pages.incrementAndGet()
            return SourceResult.Success(NovelChapterContent("text", listOf(
                NovelChapterBlock(text = "[IMG:file:///other-book.png]"),
                NovelChapterBlock(imageUrl = "content://other"),
                NovelChapterBlock(imageUrl = "$base/art", headers = mapOf("Referer" to "$base/book", "X-Page" to "test")),
            )))
        }
    }

    private class Origin : Closeable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:" + server.localPort
        val accepted = AtomicInteger()
        val rejected = AtomicInteger()
        private val pixels = ByteArrayOutputStream().use {
            val bitmap = Bitmap.createBitmap(90, 126, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.GREEN)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            bitmap.recycle()
            it.toByteArray()
        }
        private val worker = thread(isDaemon = true, name = "cover-page-origin") {
            while (!server.isClosed) try {
                server.accept().use { client ->
                    client.soTimeout = 4_000
                    val input = client.getInputStream().bufferedReader()
                    val lines = generateSequence { input.readLine() }.takeWhile { it.isNotBlank() }.toList()
                    val valid = lines.firstOrNull()?.startsWith("GET /art ") == true &&
                        lines.any { it.equals("Referer: $base/book", true) } &&
                        lines.any { it.equals("X-Page: test", true) }
                    if (valid) accepted.incrementAndGet() else rejected.incrementAndGet()
                    val bytes = if (valid) pixels else byteArrayOf()
                    val status = if (valid) "200 OK" else "403 Forbidden"
                    client.getOutputStream().apply {
                        write(("HTTP/1.1 $status\r\nContent-Type: image/png\r\nContent-Length: " +
                            bytes.size + "\r\nConnection: close\r\n\r\n").toByteArray())
                        write(bytes)
                        flush()
                    }
                }
            } catch (_: IOException) { }
        }
        override fun close() {
            server.close()
            worker.join(5_000L)
        }
    }

    private fun <T> background(block: suspend () -> T): T {
        val result = CompletableFuture.supplyAsync { runBlocking { block() } }
        try {
            ui.waitUntil(20_000L) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                result.isDone
            }
            return result.get()
        } finally { result.cancel(true) }
    }

    @Test fun probeIsLocalAndNeverOffersUnsupportedOrLoggedOutAccounts() = runBlocking {
        val context = ui.activity.applicationContext
        val text = Pages(context, "", SourceCapabilities(supportOnlineText = true))
        sources.addSource(text)
        assertFalse(canPickOnlineCoverArtwork(info, sources))
        val source = Pages(context, "", SourceCapabilities(supportComic = true, downloadRequiresLogin = true))
        sources.addSource(source)
        assertFalse(canPickOnlineCoverArtwork(info, sources))
        source.loggedIn = true
        assertTrue(canPickOnlineCoverArtwork(info, sources))
        assertFalse(canPickOnlineCoverArtwork(CoverInfo(CoverTarget.Shelf(
            Book(1, "not a favorite", filePath = "book.epub")), emptyList()), sources))
        sources.setSourceEnabled(source.id, false)
        assertFalse(canPickOnlineCoverArtwork(info, sources))
        assertEquals(0, source.catalogs.get() + text.catalogs.get())
    }

    @Test fun lazyImagesNeverInheritCredentialsAcrossAnOriginChange() {
        val page = "https://example.invalid/page"
        val headers = mapOf("Referer" to page, "Cookie" to "private", "X-Token" to "private",
            "Authorization" to "private")
        for (url in listOf("https://cdn.invalid/art", "https://example.invalid:8443/art", "http://example.invalid/art")) {
            assertEquals(mapOf("Referer" to page, "X-Page" to "resolved"),
                resolvedArtworkHeaders(page, url, headers, mapOf("X-Page" to "resolved")))
        }
        val same = resolvedArtworkHeaders(page, "https://example.invalid/art", headers, mapOf("cookie" to "new"))
        assertEquals("new", same["cookie"])
        assertFalse("Cookie" in same)
        assertEquals("private", same["Authorization"])
        val scope = com.example.source.js.ImportedComicSources.MEDIA_SCOPE_HEADER
        val scoped = resolvedArtworkHeaders(page, "https://cdn.invalid/art", headers + (scope to "isolated"), emptyMap())
        assertEquals("isolated", scoped[scope])
        assertEquals("", scoped["Cookie"])
    }

    @Test fun disabledReplacedLockedAndFileResolvingSourcesCannotSupplyStaleArt() {
        val context = ui.activity.applicationContext
        val source = Pages(context, "https://example.invalid", SourceCapabilities(supportComic = true, searchRequiresLogin = true))
        source.loggedIn = true
        runBlocking { sources.addSource(source) }
        var open = true
        val plan = background { onlineCoverChapters(context, info, sources) { open } }
        assertEquals(listOf("First", "Later"), plan.map { it.title })
        assertEquals(0, source.pages.get())
        val page = background { plan.first().load().single() }
        assertEquals(2, page.number)
        assertTrue(background { page.source.canCommit() })
        assertEquals(0, source.resolves.get())
        source.resolveToFile = true
        assertNull(background { CustomCoverEngine.load(context, page.source) })
        assertEquals(1, source.resolves.get())
        open = false
        assertNull(background { CustomCoverEngine.load(context, page.source) })
        open = true
        source.loggedIn = false
        assertFalse(background { page.source.canCommit() })
        assertNull(background { CustomCoverEngine.load(context, page.source) })
        source.loggedIn = true
        runBlocking { sources.setSourceEnabled(source.id, false) }
        assertTrue(background { plan.first().load() }.isEmpty())
        runBlocking { sources.addSource(Pages(context, "")); sources.setSourceEnabled(source.id, true) }
        assertTrue(background { plan.first().load() }.isEmpty())
        assertEquals(1, source.resolves.get())
        assertEquals(1, source.pages.get())
        assertFalse(background { page.source.canCommit() })
    }

    @Test fun novelUsesTypedIllustrationBlocksAndOriginalReaderHeadersOnly() {
        val context = ui.activity.applicationContext
        Origin().use { origin ->
            val source = Pages(context, origin.base, SourceCapabilities(supportOnlineText = true), supportsInlineArtwork = true)
            runBlocking { sources.addSource(source) }
            assertTrue(runBlocking { canPickOnlineCoverArtwork(info, sources) })
            assertEquals(tr("小说"), coverArtworkFormat(info, sources))
            val plan = background { onlineCoverChapters(context, info, sources) { true } }
            val page = background { plan.first().load().single() }
            val pixel = background { CustomCoverEngine.load(context, page.source) }
            assertEquals(Color.GREEN, requireNotNull(pixel).getPixel(0, 0))
            assertEquals(1, source.pages.get())
            assertEquals(0, source.resolves.get())
            assertEquals(0, origin.rejected.get())
            assertEquals(1, origin.accepted.get())
        }
    }

    @Config(qualifiers = "zh-rCN-w384dp-h840dp-300dpi")
    @Test fun longIllustrationLabelFitsOneLineBesideAdjustAtPhoneWidth() {
        val source = Pages(ui.activity.applicationContext, "", SourceCapabilities(supportOnlineText = true),
            supportsInlineArtwork = true)
        runBlocking { sources.addSource(source) }
        val editor = object : BookCoverEditor {
            override fun canOpen(target: CoverTarget) = target == info.target
        }
        ui.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(
                    LocalReduceMotion provides true, LocalWenkuReduceMotion provides true,
                    LocalBookCoverEditor provides editor,
                ) {
                    BookCoverSheet(info, sources, null, false, onDismiss = {}, onSave = { _, _ -> }, onReset = {})
                }
            }
        }
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("cover-inside").fetchSemanticsNodes().isNotEmpty() }
        val inside = ui.onNodeWithTag("cover-inside").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val adjust = ui.onNodeWithTag("cover-adjust").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(inside.top, adjust.top, 1f)
        assertEquals(inside.width, adjust.width, 1f)
        for (label in listOf(tr("从书内插图选取"), tr("微调当前封面"))) {
            val layouts = mutableListOf<TextLayoutResult>()
            val node = ui.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val text = layouts.single()
            val detail = "$label size=" + text.size + " paragraph=" + text.multiParagraph.width + "x" +
                text.multiParagraph.height + " visible=" + text.getLineLeft(0) + ".." + text.getLineRight(0) +
                " lower=" + text.getLineBottom(0)
            assertEquals(detail, 1, text.lineCount)
            assertFalse(detail, text.isLineEllipsized(0))
            assertEquals(detail, label.length, text.getLineEnd(0, visibleEnd = true))
            // GetTextLayoutResult returns centered paragraph coordinates, while the
            // unweighted text itself wraps to the glyph width. Compare like frames.
            val width = text.getLineRight(0) - text.getLineLeft(0)
            assertTrue(detail, text.getLineLeft(0) >= -1f && text.getLineRight(0) <= text.multiParagraph.width + 1f)
            assertTrue(detail, width <= text.size.width + 1f)
            assertTrue(detail, text.getLineBottom(0) <= text.size.height + 1f)
            val slot = if (label == tr("从书内插图选取")) inside else adjust
            val bounds = node.fetchSemanticsNode().boundsInRoot
            assertTrue(detail, width <= bounds.width + 1f)
            assertTrue(detail, bounds.left >= slot.left && bounds.right <= slot.right)
            assertTrue(detail, bounds.top >= slot.top && bounds.bottom <= slot.bottom)
        }
        assertEquals(0, source.catalogs.get())
    }

    @Test fun onlineFavoriteOpensCropAndReturnsToSameGridWithoutUsingTheReaderBehindIt() {
        val context = ui.activity.applicationContext
        Origin().use { origin ->
            val source = Pages(context, origin.base)
            runBlocking { sources.addSource(source) }
            val wrongSource = AtomicInteger()
            val editor = object : BookCoverEditor {
                override fun canOpen(target: CoverTarget) = target == info.target
            }
            var saved: ByteArray? = null
            ui.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(
                        LocalReduceMotion provides true, LocalWenkuReduceMotion provides true,
                        LocalBookCoverEditor provides editor,
                    ) {
                        OnlineComicReaderScreen(
                            title = "background", imageUrls = emptyList(), loading = false, error = null,
                            resolveImage = { wrongSource.incrementAndGet(); null }, onBack = {}, onRetry = {},
                        )
                        BookCoverSheet(info, sources, null, false, onDismiss = {},
                            onSave = { bytes, local -> assertNull(local); saved = bytes }, onReset = {})
                    }
                }
            }
            fun press(tag: String) {
                val ready = hasTestTag(tag) and isEnabled()
                ui.waitUntil(20_000L) {
                    ui.mainClock.advanceTimeBy(48)
                    ui.onAllNodes(ready).fetchSemanticsNodes().isNotEmpty()
                }
                ui.onNode(ready).assertIsDisplayed().performClick()
            }
            ui.waitUntil(8_000L) { ui.onAllNodesWithTag("cover-inside").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(0, source.catalogs.get())
            press("cover-inside")
            press("cover-artwork-page-2")
            press("cover-cancel")
            press("cover-artwork-page-2")
            ui.onNodeWithTag("cover-gallery").assertDoesNotExist()
            press("cover-done")
            ui.waitUntil(12_000) {
                ui.mainClock.advanceTimeBy(48)
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                saved != null
            }
            val jpeg = requireNotNull(saved)
            val output = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            assertTrue(Color.green(output.getPixel(360, 504)) > 220)
            output.recycle()
            assertEquals(1, source.catalogs.get())
            assertEquals(1, source.pages.get())
            assertEquals(0, wrongSource.get())
            assertEquals(0, origin.rejected.get())
            assertTrue(origin.accepted.get() > 0)
        }
    }
}
