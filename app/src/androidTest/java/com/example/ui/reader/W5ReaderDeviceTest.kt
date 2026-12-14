@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui.reader

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.graphics.HardwareRendererCompat
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.i18n.tr
import com.example.ui.ReaderScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.pageturn.PageTurnType
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Debug AVD only. In-memory book, dedicated settings and a capture of the test root, never the display. */
@RunWith(AndroidJUnit4::class)
class W5ReaderDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun cornerAndCylinderRestoreTheSameOpening() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val options = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                super.getSharedPreferences("w5_synthetic_reader", android.content.Context.MODE_PRIVATE)
        }
        val prefs = PreferencesManager(options).apply {
            readerTheme = 1
            fontFamilyIndex = 1
            pageTurnMode = PageTurnType.COVER.id
            showOverlayHeaderFooter = true
        }
        val book = Book(id = 752109, title = "渡口拾光", filePath = "memory", totalChapters = 1)
        val chapter = Chapter(bookId = book.id, chapterOrder = 0, title = "天亮以前",
            content = "第一班渡船刚刚离岸。\n" +
                "桥洞下的潮水漫过一级石阶。船尾那盏纸灯在雾里远去，留下一道细细的金线。\n".repeat(90))
        val directory = File(context.cacheDir, "w5").apply { mkdirs() }
        fun snapshot(name: String) {
            compose.waitForIdle()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            try {
                File(directory, "$name.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally { bitmap.recycle() }
        }
        var exits = 0
        val drawing = HardwareRendererCompat.isDrawingEnabled()
        HardwareRendererCompat.setDrawingEnabled(true)
        try {
            compose.setContent {
                val tts = remember { TtsManager(context) }
                DisposableEffect(tts) { onDispose { tts.release() } }
                MyApplicationTheme(darkTheme = false) {
                    CompositionLocalProvider(
                        LocalRenderQuality provides RenderQuality.HIGH, LocalReduceMotion provides false,
                    ) {
                        ReaderScreen(
                            book = book, bookTitle = book.title, chapters = listOf(chapter),
                            readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                            onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = { exits++ },
                            onUpdateProgress = { _, _, _, _ -> }, prefs = prefs, ttsManager = tts,
                            highlights = emptyList(), bookmarks = emptyList(),
                            onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                            onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                            searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                        )
                    }
                }
            }
            val opening = hasText("第一班渡船", substring = true)
            compose.waitUntil(20_000) { compose.onAllNodes(opening).fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            val before = compose.onAllNodes(opening).onFirst().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val viewport = compose.onRoot().fetchSemanticsNode().boundsInRoot
            val footer = compose.onNode(hasClickAction() and hasText("%", substring = true))
            footer.assertIsDisplayed().performTouchInput { down(Offset(width - 10.dp.toPx(), center.y)) }
            try {
                compose.mainClock.advanceTimeBy(560)
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText(tr("本章约剩"), substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                snapshot("reader-peel")
            } finally { footer.performTouchInput { up() } }
            compose.mainClock.advanceTimeBy(580)
            compose.onNodeWithText(tr("本章约剩"), substring = true).assertDoesNotExist()
            compose.onRoot().performTouchInput { click(center) }
            compose.waitUntil(8_000) {
                compose.onAllNodesWithContentDescription(scrubberEntryLabel()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription(scrubberEntryLabel()).assertIsDisplayed().performClick()
            compose.mainClock.advanceTimeBy(800)
            val cylinder = compose.onNodeWithTag("reader-page-cylinder").assertIsDisplayed()
            assertEquals(viewport, cylinder.fetchSemanticsNode().boundsInRoot)
            snapshot("reader-cylinder")
            compose.onNodeWithText(tr("取消")).assertIsDisplayed().performClick()
            compose.mainClock.advanceTimeBy(640)
            cylinder.assertDoesNotExist()
            compose.onNodeWithTag("reader-progress-track").assertDoesNotExist()
            assertEquals(before, compose.onAllNodes(opening).onFirst().assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
            assertEquals(0, exits)
            snapshot("reader-return")
        } finally {
            HardwareRendererCompat.setDrawingEnabled(drawing)
        }
    }
}
