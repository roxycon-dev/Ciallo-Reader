package com.example.ui.cover

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.CoverInfo
import com.example.data.CoverTarget
import com.example.data.favorite.FavoriteEntity
import com.example.i18n.pageOf
import com.example.source.SourceManager
import com.example.ui.ComicReaderScreen
import com.example.ui.OnlineComicReaderScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.reader.NovelImageFullscreenViewer
import com.example.ui.reader.NovelInlineImage
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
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
    private val databaseSlot = AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }
    private lateinit var database: AppDatabase

    // Robolectric drops SQLite connections between tests but the process singleton can survive.
    @Before fun installTestDatabase() {
        database = Room.inMemoryDatabaseBuilder(compose.activity, AppDatabase::class.java).build()
        databaseSlot.set(null, database)
    }

    @After fun releaseTestDatabase() {
        databaseSlot.set(null, null)
        database.close()
    }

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
        assertEquals(color, requireNotNull(decodePicked()).getPixel(0, 0))
    }

    private fun decodePicked(): Bitmap? {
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
            return decoding.get()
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
        val sources = SourceManager()
        render {
            BookArtworkPickerSheet(
                CoverInfo(CoverTarget.Shelf(chapters.first()), chapters),
                sources, rememberBookArtworkPickerState(), {},
            ) { source, _ -> editor.picked = source }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("选择章节").fetchSemanticsNodes().isNotEmpty()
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

    @Config(qualifiers = "zh-rCN-w320dp-h640dp-320dpi")
    @Test fun favoriteKeepsChapterAndScrollAcrossPickerRemountAndRevokesChosenPageOnLock() {
        val dao = AppDatabase.getDatabase(compose.activity).bookDao()
        val chapters = listOf(Color.RED, Color.BLUE, Color.GREEN, Color.YELLOW).mapIndexed { i, color ->
            val dir = File(root, "comics_favorite_$i")
            val chapter = Book(
                id = 240 + i, title = "favorite", filePath = dir.path, contentType = "COMIC",
                category = when (i) { 1 -> "locked"; 2 -> "second"; else -> "first" },
                sourceId = "source", comicId = if (i == 3) "foreign" else "comic",
                comicChapterId = "work-part-$i", comicChapterTitle = "Part $i", comicChapterIndex = i,
            )
            val image = File(dir, "original.png").artworkPng(color).path
            runBlocking {
                dao.insertBook(chapter)
                dao.insertChapters(List(42) { page ->
                    Chapter(bookId = chapter.id, chapterOrder = page, title = "page", content = image)
                })
            }
            chapter
        }
        val info = CoverInfo(CoverTarget.Favorite(FavoriteEntity("source", "comic", "favorite")), chapters)
        val sources = SourceManager()
        assertTrue(runBlocking { canPickCoverArtwork(compose.activity, info, sources, editor::canOpen) })
        var mounted by mutableStateOf(true)
        lateinit var holder: BookArtworkPickerState
        var pickedBook: Book? = null
        val chapterKey = "local-${chapters[2].id}"
        render {
            val state = rememberBookArtworkPickerState()
            holder = state
            CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                if (mounted) {
                    BookArtworkPickerSheet(info, sources, state, {}) { source, book ->
                        editor.picked = source
                        pickedBook = book
                        mounted = false
                    }
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("cover-artwork-chapters").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("cover-artwork-chapters").performClick()
        compose.onNodeWithText("Part 1").assertDoesNotExist()
        compose.onNodeWithText("Part 3").assertDoesNotExist()
        compose.onNodeWithTag("cover-artwork-chapter-$chapterKey").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("cover-artwork-grid").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) {
            compose.mainClock.advanceTimeBy(32L)
            holder.gridFor(chapterKey).layoutInfo.totalItemsCount == 42
        }
        // Wait for the new chapter's actual thumbnails, not just LazyGrid's first
        // layout. Otherwise a programmatic jump races the pending first composition.
        compose.onNodeWithText("Part 2").assertIsDisplayed()
        fun awaitThumbnail(tag: String) {
            compose.waitUntil(10_000) {
                // The sheet owns a separate window recomposer. Flush pending IO
                // snapshot writes before stepping it on Robolectric's paused looper.
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                compose.mainClock.advanceTimeBy(32L)
                compose.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
        }
        for (number in 1..4) awaitThumbnail("cover-artwork-page-$number")
        compose.waitForIdle()
        val grid = holder.gridFor(chapterKey)
        compose.onNodeWithTag("cover-artwork-grid").performScrollToIndex(22)
        val page = "cover-artwork-page-25"
        try {
            // Concurrent completions must enable every fully visible cell.
            for (number in 23..26) awaitThumbnail("cover-artwork-page-$number")
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError(
                "Missing $page, section=" + holder.selectedKey + " first=" + grid.firstVisibleItemIndex +
                    " total=" + grid.layoutInfo.totalItemsCount + " visible=" +
                    grid.layoutInfo.visibleItemsInfo.map { it.key } + " pages=" +
                    holder.cachedPages?.third?.size + " grid=" +
                    compose.onNodeWithTag("cover-artwork-grid").printToString(maxDepth = 2),
                timeout,
            )
        }
        val before = compose.runOnIdle {
            holder.gridFor(chapterKey).let { it.firstVisibleItemIndex to it.firstVisibleItemScrollOffset }
        }
        assertTrue(before.first > 0)
        compose.onNodeWithTag(page).performClick()
        assertEquals(chapters[2], pickedBook)
        assertPicked(Color.GREEN)
        compose.runOnIdle { mounted = true }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("cover-artwork-grid").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Part 2").assertIsDisplayed()
        assertEquals(before, compose.runOnIdle {
            holder.gridFor(chapterKey).let { it.firstVisibleItemIndex to it.firstVisibleItemScrollOffset }
        })
        compose.runOnIdle { editor.available = false }
        compose.onNodeWithTag("cover-artwork-grid").assertDoesNotExist()
        assertNull(decodePicked())
    }

    @Test fun favoriteOnlyOffersMatchingAuthorizedNovelIllustrations() {
        val dao = AppDatabase.getDatabase(compose.activity).bookDao()
        val novel = Book(
            id = 258, title = "Novel", filePath = File(root, "imports/novel.epub").path,
            sourceId = "text-source", comicId = "novel-key",
        )
        val art = File(root, "epub_images/${novel.id}/original.png").artworkPng(Color.MAGENTA)
        runBlocking {
            dao.insertBook(novel)
            dao.insertChapters(listOf(Chapter(bookId = novel.id, chapterOrder = 0, title = "A",
                content = "[IMG:${art.path}|64|96]")))
        }
        val info = CoverInfo(CoverTarget.Favorite(FavoriteEntity("text-source", "novel-key", "Novel")), listOf(novel))
        val sources = SourceManager()
        assertTrue(coverArtworkIsNovel(info, sources))
        assertEquals("EPUB", coverArtworkFormat(info, sources))
        assertTrue(runBlocking { canPickCoverArtwork(compose.activity, info, sources, editor::canOpen) })
        assertFalse(runBlocking {
            canPickCoverArtwork(compose.activity, info.copy(chapters = listOf(novel.copy(category = "locked"))),
                sources, editor::canOpen)
        })
        render {
            BookArtworkPickerSheet(info, sources, rememberBookArtworkPickerState(), {}) { source, chapter ->
                assertEquals(novel, chapter)
                editor.picked = source
            }
        }
        val tile = "cover-artwork-page-1"
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag(tile) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("从书内插图选取").assertIsDisplayed()
        compose.onNodeWithTag(tile).performClick()
        assertPicked(Color.MAGENTA)
    }
}
