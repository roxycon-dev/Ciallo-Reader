@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui.reader

import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import com.example.R
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** No production Room data, source accounts, system settings or external network. */
class ReaderTypesettingDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun coldPrivateFontLoadsBeforeRestoringPixelsInsideALine() {
        val context = compose.activity
        val name = "reader-font-anchor-" + UUID.randomUUID()
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(key: String?, mode: Int): SharedPreferences =
                context.getSharedPreferences(name, mode)
        }
        val font = runBlocking {
            context.resources.openRawResource(R.font.noto_sans_sc_variable).use {
                installReaderFont(isolated, it, "Anchor")
            }
        }
        try {
            val prefs = PreferencesManager(isolated).apply {
                customFontPath = font.absolutePath
                fontFamilyIndex = 4
                pageTurnMode = PageTurnType.SCROLL.id
            }
            val book = Book(id = 751618, title = "岸边", filePath = "memory", totalChapters = 1, scrollOffset = 470)
            val chapter = Chapter(bookId = book.id, chapterOrder = 0, title = "河畔",
                content = (1..96).joinToString("\n") { "中章第 $it 行的正文。" })
            val progress = java.util.concurrent.CopyOnWriteArrayList<Int>()
            compose.setContent {
                val tts = remember { TtsManager(context) }
                DisposableEffect(tts) { onDispose { tts.release() } }
                MyApplicationTheme {
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = listOf(chapter),
                        readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                        onUpdateProgress = { _, _, offset, _ -> progress += offset }, prefs = prefs, ttsManager = tts,
                        highlights = emptyList(), bookmarks = emptyList(),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                    )
                }
            }
            compose.waitUntil(20_000) { progress.isNotEmpty() }
            compose.mainClock.advanceTimeBy(750)
            compose.waitForIdle()
            val rail = compose.onNode(hasScrollAction() and hasAnyDescendant(
                hasText("行的正文", substring = true)), useUnmergedTree = true)
            assertEquals(470f, rail.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value(), .1f)
            assertTrue("Intermediate fallback position leaked: $progress", progress.all { it == 470 })
        } finally {
            font.delete()
            context.deleteSharedPreferences(name)
        }
    }

    @Test fun reopenOldPositionThenChangePresetAndScrollBackToTheSamePassage() {
        val context = compose.activity
        val name = "reader-typography-" + UUID.randomUUID()
        val prefs = PreferencesManager(object : ContextWrapper(context) {
            override fun getSharedPreferences(key: String?, mode: Int): SharedPreferences =
                context.getSharedPreferences(name, mode)
        }).apply {
            fontSize = 18f
            firstLineIndent = true
            lineHeight = 28f
            pageTurnMode = PageTurnType.COVER.id
            showOverlayHeaderFooter = true
            paperTextureStrength = 2
            paperBleedThrough = 1
            readerTheme = 2
            readerFollowSystemBrightness = true
            blueLightFilter = true
            blueLightAlpha = .32f
        }
        val raw = (1..150).joinToString("\r\n\r\n") {
            " \t航程${it.toString().padStart(3, '0')}，潮水漫过木栈道，风吹开扉页。  "
        }
        val anchor = "航程087"
        val previous = raw.split('\n').joinToString("\n") { if (it.isNotBlank()) "　　$it" else it }
        val saved = previous.indexOf(anchor)
        val book = Book(id = 751617, title = "潮汐", filePath = "memory", totalChapters = 1, scrollOffset = saved)
        val chapter = Chapter(bookId = book.id, chapterOrder = 0, title = "离岸", content = raw)
        val reports = mutableListOf<Int>()
        fun visible() = compose.onAllNodesWithText(anchor, substring = true)
            .fetchSemanticsNodes().any { it.boundsInRoot.height > 0 }
        fun settings() {
            if (compose.onAllNodesWithContentDescription(tr("排版设置")).fetchSemanticsNodes().isEmpty())
                compose.onRoot().performTouchInput { click(center) }
            compose.onNodeWithContentDescription(tr("排版设置")).performClick()
        }
        fun choose(label: String) {
            compose.onNodeWithText(tr(label)).performScrollTo().assertIsDisplayed().performClick()
            compose.waitForIdle()
        }
        fun close() {
            compose.onNodeWithContentDescription(tr("关闭阅读排版")).performClick()
            compose.waitForIdle()
        }
        fun snapshot(file: String) {
            if (compose.onAllNodesWithContentDescription(tr("排版设置")).fetchSemanticsNodes().isNotEmpty()) {
                compose.onRoot().performTouchInput { click(center) }
                compose.waitForIdle()
                compose.onNodeWithContentDescription(tr("排版设置")).assertDoesNotExist()
            }
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            try {
                File(context.cacheDir, "typesetting-$file.png").outputStream().use { out ->
                    check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out))
                }
            } finally { image.recycle() }
        }
        try {
            compose.setContent {
                val tts = remember { TtsManager(context) }
                DisposableEffect(tts) { onDispose { tts.release() } }
                MyApplicationTheme(darkTheme = false) {
                    CompositionLocalProvider(
                        LocalRenderQuality provides RenderQuality.MID, LocalReduceMotion provides true,
                    ) {
                        ReaderScreen(
                            book = book, bookTitle = book.title, chapters = listOf(chapter),
                            readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                            onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                            onUpdateProgress = { _, _, offset, _ -> reports += offset }, prefs = prefs, ttsManager = tts,
                            highlights = emptyList(), bookmarks = emptyList(),
                            onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                            onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                            searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                        )
                    }
                }
            }
            compose.waitUntil(25_000) { visible() && reports.isNotEmpty() }
            assertEquals(saved, reports.last())
            assertEquals(28f / 18f, prefs.lineHeightMultiplier, .0001f)
            snapshot("legacy")
            settings()
            choose("雅致纸书")
            assertEquals(18.5f, prefs.fontSize, .001f)
            choose("大字护眼")
            val slider = compose.onNode(hasContentDescription(tr("段间距")) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            slider.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(14f)) }
            compose.mainClock.advanceTimeBy(160)
            close()
            compose.waitUntil(15_000) { visible() && prefs.paragraphSpacingDp == 14f }
            assertEquals(450, prefs.fontWeightValue)
            assertEquals(1.85f, prefs.lineHeightMultiplier, .0001f)
            assertTrue(prefs.readerFollowSystemBrightness && prefs.blueLightFilter)
            assertEquals(.32f, prefs.blueLightAlpha, .0001f)
            assertEquals(2, prefs.paperTextureStrength)
            assertEquals(1, prefs.paperBleedThrough)
            assertEquals(saved, reports.last())
            snapshot("large")
            settings()
            choose("上下滚动")
            close()
            val rail = hasScrollAction() and hasAnyDescendant(hasText(anchor, substring = true))
            compose.waitUntil(20_000) {
                visible() && prefs.pageTurnMode == PageTurnType.SCROLL.id &&
                    compose.onAllNodes(rail, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            snapshot("scroll")
            settings()
            choose("覆盖")
            close()
            compose.waitUntil(20_000) {
                visible() && prefs.pageTurnMode == PageTurnType.COVER.id &&
                    compose.onAllNodes(rail, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
            }
            assertTrue("Returned to the same printed line: $reports", kotlin.math.abs(saved - reports.last()) <= 4)
            snapshot("return")
        } finally {
            context.deleteSharedPreferences(name)
        }
    }
}
