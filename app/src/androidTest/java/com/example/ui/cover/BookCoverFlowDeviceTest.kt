package com.example.ui.cover

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.MainViewModel
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.Chapter
import com.example.data.DEFAULT_CATEGORY
import com.example.data.customCoverFile
import com.example.data.favorite.FavoriteEntity
import com.example.i18n.tr
import com.example.source.SourceManager
import com.example.ui.HomeScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real single-selection entry -> renderer -> crop -> Room -> default -> undo.
 * Only runs on an emulator and only touches its own synthetic row and files. */
@RunWith(AndroidJUnit4::class)
class BookCoverFlowDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComicReaderTestActivity>()
    private val title = "云海" + UUID.randomUUID().toString().take(5)

    private fun waitFor(matcher: SemanticsMatcher) {
        ui.waitUntil(15_000L) {
            ui.mainClock.advanceTimeBy(80)
            ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openEditor() {
        val card = hasContentDescription(title) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)
        waitFor(card)
        ui.waitUntil(8_000) {
            ui.mainClock.advanceTimeBy(48)
            !com.example.ui.wenku.WenkuSheetRegistry.anyOpen && ui.onNode(card).isDisplayed()
        }
        ui.onNode(card).performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
        openEditorFromSelection()
    }

    private fun openEditorFromSelection() {
        waitFor(hasContentDescription(tr("更多")))
        ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithContentDescription(tr("更多")).assertIsDisplayed().performClick()
        waitFor(hasText(tr("更换封面")))
        ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithText(tr("更换封面")).performClick()
        waitFor(hasTestTag("cover-adjust") and isEnabled())
        ui.mainClock.advanceTimeBy(450)
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun shelfLongPressAdjustSaveRestoreAndUndo() {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.MODEL.contains("sdk", true))
        val context = ui.activity.application
        val dir = File(context.filesDir, "epub_covers").apply { mkdirs() }
        val file = File.createTempFile("proof-", ".png", dir)
        val pixels = Bitmap.createBitmap(400, 560, Bitmap.Config.ARGB_8888)
        pixels.eraseColor(Color.rgb(40, 115, 184))
        file.outputStream().use { assertTrue(pixels.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        pixels.recycle()
        val dao = AppDatabase.getDatabase(context).bookDao()
        val id = runBlocking {
            dao.insertBook(Book(title = title, filePath = file.path + ".epub", coverUri = file.path)).toInt()
        }
        val model = ui.runOnUiThread { ViewModelProvider(ui.activity)[MainViewModel::class.java] }
        val was3d = model.prefs.shelfUses3dView
        val oldHint = model.prefs.shelfDragHintShown
        var savedPath: String? = null
        try {
            model.prefs.shelfUses3dView = false
            model.prefs.shelfDragHintShown = 3
            val sources = SourceManager()
            val today = MutableStateFlow(0L)
            val days = MutableStateFlow(0)
            ui.mainClock.autoAdvance = false
            ui.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWenkuReduceMotion provides true) {
                        BookCoverHost(model, sources) {
                            val books by model.allBooks.collectAsState()
                            HomeScreen(
                                books = books.filter { it.id == id },
                                categories = listOf(CategoryEntity(1, DEFAULT_CATEGORY, false)),
                                onBookClick = { fail("Unexpected reader navigation") },
                                onImportClick = {}, onAddCategory = {}, onSettingsClick = {},
                                onNavigateToShelf = {}, onNavigateToStats = {}, todayReadSecondsFlow = today,
                                streakDaysFlow = days, onDeleteBook = {}, onMoveBook = { _, _ -> },
                            )
                        }
                    }
                }
            }
            openEditor()
            ui.onNodeWithText("EPUB · " + tr("原书自带")).assertExists()
            ui.onNodeWithTag("cover-default").assertDoesNotExist()
            ui.onNodeWithTag("cover-sync").assertDoesNotExist()
            waitFor(hasTestTag("cover-preview-2d"))
            ui.onNodeWithText(tr("3D 书脊")).performClick()
            waitFor(hasTestTag("cover-preview-3d"))
            ui.onNodeWithText(tr("2D 书卡")).performClick()
            waitFor(hasTestTag("cover-preview-2d"))
            ui.onNodeWithTag("cover-adjust").performScrollTo().performClick()
            waitFor(hasTestTag("cover-stage"))
            waitFor(hasTestTag("cover-done") and isEnabled())
            ui.onNodeWithTag("cover-done").performClick()
            fun row() = model.allBooks.value.first { it.id == id }
            ui.waitUntil(15_000) {
                ui.mainClock.advanceTimeBy(80)
                row().customCoverUri != null && ui.onAllNodesWithTag("cover-done").fetchSemanticsNodes().isEmpty()
            }
            savedPath = requireNotNull(row().customCoverUri)
            assertEquals(file.path, row().coverUri)
            val out = BitmapFactory.decodeFile(savedPath)
            assertEquals(720, out.width)
            assertEquals(1008, out.height)
            assertTrue(Color.blue(out.getPixel(360, 504)) > 160)
            out.recycle()
            ui.mainClock.advanceTimeBy(700)
            openEditor()
            ui.onNodeWithText("EPUB · " + tr("自定义封面")).assertExists()
            ui.onNodeWithTag("cover-default").performScrollTo().performClick()
            waitFor(hasText(tr("撤销")))
            assertNull(runBlocking { dao.getBookById(id) }?.customCoverUri)
            assertTrue(File(savedPath).isFile)
            ui.onNodeWithText(tr("撤销")).performClick()
            ui.waitUntil(8_000) {
                ui.mainClock.advanceTimeBy(80)
                runBlocking { dao.getBookById(id) }?.customCoverUri == savedPath
            }
            assertTrue(file.isFile)
        } finally {
            ui.mainClock.autoAdvance = true
            model.prefs.shelfUses3dView = was3d
            model.prefs.shelfDragHintShown = oldHint
            runBlocking {
                dao.getBookById(id)?.takeIf { it.title == title && it.coverUri == file.path }?.let {
                    dao.deleteBook(it)
                    customCoverFile(context.filesDir, it.customCoverUri ?: savedPath)?.delete()
                }
            }
            file.delete()
        }
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun archiveFavoriteUsesDownloadedPagesAndCropBackRestoresTheSameGallery() {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.MODEL.contains("sdk", true))
        val context = ui.activity.application
        val db = AppDatabase.getDatabase(context)
        val books = db.bookDao()
        val favorites = db.favoriteDao()
        val favorite = FavoriteEntity("local-art-fixture", UUID.randomUUID().toString(), title)
        val model = ui.runOnUiThread { ViewModelProvider(ui.activity)[MainViewModel::class.java] }
        val was3d = model.prefs.favoritesUse3dView
        val oldHint = model.prefs.shelfDragHintShown
        val chapterRows = ArrayList<Book>(2)
        val dirs = ArrayList<File>(2)
        try {
            // Files are laid out exactly as DownloadManager leaves downloaded pages.
            // Chapter 1 has no page 19; Chapter 2 has enough pages to require a vertical scroll.
            for (chapter in 1..2) {
                val dir = File(context.filesDir, "comics_cover_test_" + UUID.randomUUID()).apply { check(mkdir()) }
                dirs += dir
                val art = File(dir, "chapter.png")
                val bitmap = Bitmap.createBitmap(240, 336, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(if (chapter == 1) Color.BLUE else Color.RED)
                    art.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                } finally {
                    bitmap.recycle()
                }
                val count = if (chapter == 1) 3 else 27
                chapterRows += runBlocking {
                    books.insertBookWithChapters(
                        Book(
                            title = "测试第" + chapter + "话", filePath = dir.path, totalChapters = count,
                            contentType = "COMIC", sourceId = favorite.sourceId, comicId = favorite.comicId,
                            comicChapterId = "local-" + chapter, comicChapterIndex = chapter - 1,
                            comicWorkTitle = title, comicChapterTitle = "测试第" + chapter + "话",
                            lastReadTime = (3 - chapter).toLong(),
                        ),
                        List(count) { page ->
                            Chapter(bookId = 0, chapterOrder = page, content = art.path, title = "测试页")
                        },
                    )
                }
            }
            runBlocking { favorites.insertFavorite(favorite) }
            model.prefs.favoritesUse3dView = true
            model.prefs.shelfDragHintShown = 3
            val sources = SourceManager()
            val today = MutableStateFlow(0L)
            val days = MutableStateFlow(0)
            ui.mainClock.autoAdvance = false
            ui.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWenkuReduceMotion provides true) {
                        BookCoverHost(model, sources) {
                            val items by model.favoriteItems.collectAsState()
                            HomeScreen(
                                books = emptyList(), categories = listOf(CategoryEntity(1, DEFAULT_CATEGORY, false)),
                                favoriteItems = items.filter { it.favorite.comicId == favorite.comicId },
                                onBookClick = { fail("Unexpected shelf reader navigation") },
                                onOpenFavorite = { fail("Unexpected online navigation") },
                                onImportClick = {}, onAddCategory = {}, onSettingsClick = {},
                                onNavigateToShelf = {}, onNavigateToStats = {}, todayReadSecondsFlow = today,
                                streakDaysFlow = days, onDeleteBook = {}, onMoveBook = { _, _ -> },
                            )
                        }
                    }
                }
            }
            ui.waitUntil(10_000) {
                ui.mainClock.advanceTimeBy(80)
                model.favoriteItems.value.any { it.favorite.comicId == favorite.comicId }
            }
            ui.mainClock.advanceTimeBy(650)
            val manage = hasContentDescription(ui.activity.getString(com.example.R.string.shelf_manage))
            if (!ui.onNode(manage).isDisplayed()) {
                // performScrollToNode cannot drive an off-screen lazy grid on a frozen frame clock.
                ui.mainClock.autoAdvance = true
                try {
                    ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
                        .performScrollToKey("favorites_3d")
                    ui.waitForIdle()
                } finally { ui.mainClock.autoAdvance = false }
            }
            ui.onNode(manage).assertIsDisplayed().performClick()
            openEditorFromSelection()
            waitFor(hasTestTag("cover-preview-3d"))
            ui.onNodeWithTag("cover-preview-2d").assertDoesNotExist()
            ui.onNodeWithTag("cover-sync").assertDoesNotExist()
            waitFor(hasTestTag("cover-inside") and isEnabled())
            ui.onNodeWithTag("cover-inside").performScrollTo().performClick()
            waitFor(hasTestTag("cover-artwork-chapters"))
            ui.onNodeWithTag("cover-artwork-chapters").performClick()
            val second = "cover-artwork-chapter-local-" + chapterRows[1].id
            waitFor(hasTestTag(second))
            ui.onNodeWithTag(second).performClick()
            waitFor(hasTestTag("cover-artwork-grid"))
            val grid = ui.onNodeWithTag("cover-artwork-grid")
            val page = "cover-artwork-page-19"
            val ready = hasTestTag(page) and isEnabled()
            ui.mainClock.autoAdvance = true
            try {
                grid.performScrollToIndex(18)
                ui.waitForIdle()
            } finally { ui.mainClock.autoAdvance = false }
            waitFor(ready)
            val scroll = grid.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            assertTrue("The test never left the first rows", scroll > 0f)
            fun choosePage() {
                ui.onNode(ready).assertIsDisplayed().performClick()
                waitFor(hasTestTag("cover-stage"))
                waitFor(hasTestTag("cover-done") and isEnabled())
            }
            fun assertResumed() {
                waitFor(ready)
                val restored = grid.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
                assertEquals("Gallery viewport changed after crop return", scroll, restored, .01f)
                ui.onNode(ready).assertIsDisplayed()
                ui.onNodeWithTag("cover-gallery").assertDoesNotExist()
                assertNull(runBlocking { favorites.favorite(favorite.sourceId, favorite.comicId)?.customCoverPath })
            }
            choosePage()
            ui.onNodeWithTag("cover-cancel").performClick()
            assertResumed()
            choosePage()
            ui.mainClock.autoAdvance = true
            try { Espresso.pressBack() } finally { ui.mainClock.autoAdvance = false }
            assertResumed()
            choosePage()
            ui.onNodeWithTag("cover-done").performClick()
            var saved: String? = null
            ui.waitUntil(15_000) {
                ui.mainClock.advanceTimeBy(80)
                saved = runBlocking { favorites.favorite(favorite.sourceId, favorite.comicId)?.customCoverPath }
                saved != null && ui.onAllNodesWithTag("cover-done").fetchSemanticsNodes().isEmpty()
            }
            for (chapter in chapterRows) {
                assertNull("A favorite operation wrote to the shelf", runBlocking { books.getBookById(chapter.id)?.customCoverUri })
            }
            val result = BitmapFactory.decodeFile(requireNotNull(saved))
            try { assertTrue("Saved the wrong chapter color", Color.red(result.getPixel(360, 504)) > 220) }
            finally { result.recycle() }
        } finally {
            ui.mainClock.autoAdvance = true
            model.prefs.favoritesUse3dView = was3d
            model.prefs.shelfDragHintShown = oldHint
            runBlocking {
                val row = favorites.favorite(favorite.sourceId, favorite.comicId)
                favorites.deleteFavorite(favorite.sourceId, favorite.comicId)
                customCoverFile(context.filesDir, row?.customCoverPath)?.delete()
                chapterRows.forEach { chapter ->
                    books.deleteChaptersForBook(chapter.id)
                    books.deleteBook(chapter)
                }
            }
            dirs.forEach { dir ->
                File(dir, "chapter.png").delete()
                dir.delete()
            }
        }
    }
}
