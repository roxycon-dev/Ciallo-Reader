package com.example.ui.cover

import android.graphics.Color
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.CoverTarget
import com.example.i18n.pageOf
import com.example.ui.ComicReaderScreen
import com.example.ui.OnlineComicReaderScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.reader.NovelImageFullscreenViewer
import com.example.ui.reader.NovelInlineImage
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@OptIn(ExperimentalTestApi::class, ExperimentalSharedTransitionApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-420dpi")
class BookArtworkEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()
    private val root get() = compose.activity.filesDir
    private val editor = object : BookCoverEditor {
        var picked: CoverSource? = null
        var local: CoverTarget? = null
        var online: Pair<String, String>? = null
        var available by mutableStateOf(true)
        override fun canOpen(target: CoverTarget) = available && (target as? CoverTarget.Shelf)?.book?.category != "locked"
        override fun canOpenOnline(sourceId: String, comicId: String) = available
        override fun open(target: CoverTarget, source: CoverSource?) {
            local = target
            picked = source
        }
        override fun openOnline(sourceId: String, comicId: String, source: CoverSource) {
            online = sourceId to comicId
            picked = source
        }
    }

    private fun render(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalBookCoverEditor provides editor) {
                MyApplicationTheme { content() }
            }
        }
    }

    private fun more() {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithContentDescription("更多").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("更多").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()
    }

    private fun assertPicked(color: Int) {
        compose.waitUntil(10_000) {
            // The popup closes on its local composition frame clock before handoff.
            compose.mainClock.advanceTimeBy(32L)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            editor.picked != null
        }
        val ctx = compose.activity
        // Coil dispatches part of execute() to Main. Do not block Robolectric's
        // main looper with runBlocking while it is waiting for that dispatch.
        val source = requireNotNull(editor.picked)
        val decoding = java.util.concurrent.CompletableFuture.supplyAsync {
            runBlocking { CustomCoverEngine.load(ctx, source) }
        }
        try {
            compose.waitUntil(15_000) {
                compose.mainClock.advanceTimeBy(32L)
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                decoding.isDone
            }
            assertEquals(color, requireNotNull(decoding.get()).getPixel(0, 0))
        } finally {
            decoding.cancel(true)
        }
    }

    @Test fun moreMenuPicksDisplayedComicPageNotFirstPage() {
        val dir = File(root, "comics_reader")
        val book = Book(200, "comic", filePath = dir.path, contentType = "COMIC", currentChapterIndex = 1)
        val pages = listOf(Color.RED, Color.BLUE).mapIndexed { i, color ->
            Chapter(i + 1, book.id, i, "page", File(dir, "$i.png").artworkPng(color).path)
        }
        render {
            ComicReaderScreen(book, pages, onBack = {}, onUpdateProgress = { _, _, _, _ -> }, onRecordTime = {})
        }
        more()
        compose.onNodeWithText("将当前页设为封面").assertIsDisplayed().performTouchInput { click() }
        assertPicked(Color.BLUE)
        compose.onNodeWithText("将当前页设为封面").assertDoesNotExist()
        assertEquals(CoverTarget.Shelf(book), editor.local)
    }

    @Test fun onlineMenuRequiresAuthorizedRecordAndKeepsExactSourceIdentity() {
        editor.available = false
        val image = File(root, "online.png").artworkPng(Color.GREEN).readBytes()
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { origin ->
            val requests = AtomicInteger()
            val referer = "http://127.0.0.1:" + origin.localPort + "/reader"
            val page = "http://127.0.0.1:" + origin.localPort + "/page.png"
            val worker = thread(isDaemon = true, name = "online-comic-cover-origin") {
                while (!origin.isClosed) {
                    try {
                        origin.accept().use { socket ->
                            socket.soTimeout = 5_000
                            val input = socket.getInputStream().bufferedReader()
                            val headers = generateSequence { input.readLine() }.takeWhile { it.isNotBlank() }.toList()
                            val authorized = headers.any { it.equals("Referer: $referer", ignoreCase = true) } &&
                                headers.any { it.equals("X-Page-Key: Test", ignoreCase = true) }
                            val bytes = if (authorized) image else byteArrayOf()
                            val status = if (authorized) "200 OK" else "403 Forbidden"
                            if (authorized) requests.incrementAndGet()
                            socket.getOutputStream().apply {
                                write(("HTTP/1.1 $status\r\nContent-Type: image/png\r\nContent-Length: " +
                                    bytes.size + "\r\nConnection: close\r\n\r\n").toByteArray())
                                write(bytes)
                                flush()
                            }
                        }
                    } catch (_: IOException) { }
                }
            }
            try {
                render {
                    OnlineComicReaderScreen(
                        title = "online", imageUrls = listOf(page), loading = false, error = null,
                        referer = referer, imageHeaders = mapOf(page to mapOf("X-Page-Key" to "Test")),
                        onBack = {}, onRetry = {}, sourceId = "my_source", comicId = "id::with_sep",
                    )
                }
                more()
                compose.onNodeWithText("手动裁边").assertIsDisplayed()
                compose.onNodeWithText("将当前页设为封面").assertDoesNotExist()
                compose.runOnIdle { editor.available = true }
                compose.onNodeWithText("将当前页设为封面").assertIsDisplayed().performTouchInput { click() }
                assertPicked(Color.GREEN)
                compose.onNodeWithText("将当前页设为封面").assertDoesNotExist()
                assertEquals("my_source" to "id::with_sep", editor.online)
                assertTrue("Reader/cover must request an authenticated local page", requests.get() > 0)
            } finally {
                origin.close()
                worker.join(6_000)
            }
        }
    }

    @Test fun holdInlineImageOpensGalleryWithShelfAction() {
        val file = File(root, "fb2_images/205/inline.png").artworkPng(Color.MAGENTA)
        val book = Book(205, "book", filePath = File(root, "imports/book.fb2").path)
        render {
            var dialog by remember { mutableStateOf(false) }
            Box(Modifier.size(200.dp)) { NovelInlineImage(file.path, { dialog = true }) }
            if (dialog) NovelImageFullscreenViewer(file.path, { dialog = false }, book = book)
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("插图").fetchSemanticsNodes().isNotEmpty() }
        val illustration = compose.onNodeWithContentDescription("插图")
        illustration.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(800L)
        // Assert before release, so a short-click fallback cannot pass this test.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("设为书架封面").fetchSemanticsNodes().isNotEmpty() }
        illustration.performTouchInput { advanceEventTime(800L); up() }
        compose.onNodeWithText("设为书架封面").assertIsDisplayed().performClick()
        assertPicked(Color.MAGENTA)
        assertEquals(CoverTarget.Shelf(book), editor.local)
    }

    @Test fun chapterPickerSwitchesGridsAndExcludesLockedGroup() {
        val dao = AppDatabase.getDatabase(compose.activity).bookDao()
        val chapters = listOf(Color.RED, Color.BLUE, Color.GREEN).mapIndexed { i, color ->
            val dir = File(root, "comics_grid$i")
            val b = Book(210 + i, "book", filePath = dir.path, contentType = "COMIC",
                category = if (i == 2) "locked" else "visible",
                sourceId = "source", comicId = "comic", comicChapterTitle = "part$i", comicChapterIndex = i)
            runBlocking {
                dao.insertBook(b)
                dao.insertChapters(listOf(Chapter(bookId = b.id, chapterOrder = 0, title = "page",
                    content = File(dir, "page.png").artworkPng(color).path)))
            }
            b
        }
        render {
            BookArtworkPickerSheet(chapters.first(), chapters, {}) { editor.picked = it }
        }
        compose.onNodeWithText("选择章节").performClick()
        compose.onNodeWithText("part2").assertDoesNotExist()
        compose.onNodeWithText("part1").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(pageOf("1")) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(pageOf("1")).assertIsDisplayed().performClick()
        assertPicked(Color.BLUE)
    }
}
