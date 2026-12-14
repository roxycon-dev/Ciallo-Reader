@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui.reader

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Window
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.i18n.tr
import com.example.ui.ReaderScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.pageturn.PageTurnType
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Run on an isolated Android device. No images, network source, clipboard or external
 * share targets. The production lens factory and actual pointer dispatcher are used.
 * System-layer screenshots are evidence for manual inspection, NOT a magnification oracle. */
class InlineSelectionDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private data class Saved(val chapter: Int, val start: Int, val end: Int, val text: String, val underline: Boolean)

    @Test fun nativeSelectionMovesBothHandlesAndCommitsTheDisplayedRawSpan() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = compose.activity.applicationContext
        val prefs = PreferencesManager(context)
        val oldMode = prefs.pageTurnMode
        val oldEnabled = prefs.readerSelectionEnabled
        val oldHold = prefs.readerSelectionHoldMs
        val oldIndent = prefs.firstLineIndent
        val oldFont = prefs.fontSize
        val book = Book(id = 3821, title = "纸页选段验证", filePath = "memory", totalChapters = 1)
        val raw = "晨风 water 轻舟向晚，江上灯火初明。\n" +
            (1..140).joinToString("\n") { "天色未明时，渡口有三声笛响。第 $it 行。" }
        val chapter = Chapter(bookId = book.id, title = "渡口", chapterOrder = 0, content = raw)
        val commits = CopyOnWriteArrayList<Pair<Int, Int>>()
        val saved = AtomicReference<Saved?>(null)
        val tts = TtsManager(context)
        val evidence = File(requireNotNull(context.getExternalFilesDir(null)), "reader-selection").apply { mkdirs() }
        val report = StringBuilder("SDK=" + Build.VERSION.SDK_INT + "\n")
        val actions = listOf("高亮", "下划线", "批注", "查词", "复制", "摘录卡")
        fun present(label: String): Boolean = compose.onAllNodesWithText(tr(label)).fetchSemanticsNodes().isNotEmpty()
        fun confirmActions() {
            compose.waitUntil(10_000) { present("高亮") }
            actions.forEach { compose.onNodeWithText(tr(it)).assertExists() }
            compose.onNodeWithText(tr("左右滑动选页 · 点击进入")).assertDoesNotExist()
            compose.onNodeWithText(tr("正文选段")).assertDoesNotExist()
            compose.onNodeWithContentDescription(tr("更多")).assertDoesNotExist()
        }
        // Compose idle does not mean SurfaceFlinger has presented the last gesture.
        // A single callback can still describe the frame already in flight. Fence a
        // second, explicitly invalidated frame before reading the screen. On 24-28
        // use the window's completed-frame event (frame commit was added in API 29).
        fun awaitPresentedFrame() {
            repeat(2) {
                val submitted = CountDownLatch(1)
                val metrics = Window.OnFrameMetricsAvailableListener { _, _, _ -> submitted.countDown() }
                compose.runOnUiThread {
                    val window = compose.activity.window
                    val decor = window.decorView
                    check(decor.isHardwareAccelerated) { "Native handle evidence requires a HWUI window" }
                    if (Build.VERSION.SDK_INT >= 29) {
                        decor.viewTreeObserver.registerFrameCommitCallback { submitted.countDown() }
                    } else {
                        window.addOnFrameMetricsAvailableListener(metrics, Handler(Looper.getMainLooper()))
                    }
                    decor.postInvalidateOnAnimation()
                }
                try {
                    assertTrue("No committed HWUI frame before screenshot",
                        submitted.await(5, TimeUnit.SECONDS))
                } finally {
                    if (Build.VERSION.SDK_INT < 29) compose.runOnUiThread {
                        compose.activity.window.removeOnFrameMetricsAvailableListener(metrics)
                    }
                }
            }
        }
        fun capture(name: String) {
            compose.waitForIdle()
            instrumentation.waitForIdleSync()
            awaitPresentedFrame()
            assertTrue(compose.runOnIdle { compose.activity.hasWindowFocus() })
            val screen = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                File(evidence, "$name.png").outputStream().use {
                    assertTrue(screen.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally { screen.recycle() }
        }
        fun handle(first: Boolean) = compose.onNodeWithContentDescription(
            tr(if (first) "选段起点" else "选段终点")).assertIsDisplayed()
        fun drag(first: Boolean, distance: Float, name: String) {
            val from = handle(first).fetchSemanticsNode().boundsInRoot.center
            val root = compose.onRoot()
            root.performTouchInput { down(from) }
            try {
                root.performTouchInput {
                    for (n in 1..8) moveTo(from + Offset(distance * n / 8f, 0f), delayMillis = 32L)
                }
                compose.waitUntil(5_000) { !present("高亮") }
                assertNull(saved.get())
                val during = handle(first).fetchSemanticsNode().boundsInRoot.center
                assertTrue("No handle motion: $from -> $during", (during.x - from.x) * distance > 0f)
                report.append("$name $from -> $during\n")
                capture(name)
            } finally {
                root.performTouchInput { up() }
            }
            confirmActions()
        }
        try {
            prefs.pageTurnMode = PageTurnType.COVER.id
            prefs.readerSelectionEnabled = true
            prefs.readerSelectionHoldMs = 450
            prefs.firstLineIndent = true
            prefs.fontSize = 18f
            compose.setContent {
                MyApplicationTheme {
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = listOf(chapter),
                        readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                        onUpdateProgress = { _, index, offset, _ -> commits += index to offset },
                        prefs = prefs, ttsManager = tts,
                        highlights = emptyList(), bookmarks = emptyList(),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddRangeHighlight = { _, index, start, end, text, _, underline ->
                            saved.set(Saved(index, start, end, text, underline))
                        },
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                    )
                }
            }
            compose.waitUntil(20_000) {
                commits.isNotEmpty() && compose.onAllNodesWithText("water", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val body = compose.onAllNodesWithText("water", substring = true).onFirst().assertIsDisplayed()
            val result = mutableListOf<TextLayoutResult>()
            body.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
            val layout = result.first()
            val at = layout.layoutInput.text.text.indexOf("water")
            assertTrue(at >= 0)
            val point = layout.getBoundingBox(at + 2).center
            body.performTouchInput { down(point) }
            try {
                compose.mainClock.advanceTimeBy(1_450)
                compose.waitForIdle()
            } finally {
                body.performTouchInput { up() }
            }
            confirmActions()
            assertNull(saved.get())
            capture("01-selected")
            val em = layout.getBoundingBox(at - 1).height
            drag(first = false, distance = em * 1.9f, name = "02-right-drag")
            drag(first = true, distance = -em * 1.55f, name = "03-left-drag")
            capture("04-released")
            assertNull(saved.get())
            compose.onNodeWithText(tr("下划线")).performClick()
            compose.waitUntil(5_000) { saved.get() != null }
            val range = requireNotNull(saved.get())
            assertEquals(0, range.chapter)
            assertTrue(range.underline)
            assertTrue("Left handle did not extend the raw span: $range", range.start < raw.indexOf("water"))
            assertTrue("Right handle did not extend the raw span: $range", range.end > raw.indexOf("water") + 5)
            assertEquals(raw.substring(range.start, range.end), range.text)
            assertTrue(range.text.contains("water"))
            assertTrue(commits.all { it.first == 0 && it.second == 0 })
            compose.onNodeWithContentDescription(tr("选段起点")).assertDoesNotExist()
            report.append("raw = $range\nManual check: inspect lens in images 02 and 03, absent after release.\n")
        } finally {
            prefs.pageTurnMode = oldMode
            prefs.readerSelectionEnabled = oldEnabled
            prefs.readerSelectionHoldMs = oldHold
            prefs.firstLineIndent = oldIndent
            prefs.fontSize = oldFont
            try { File(evidence, "selection.txt").writeText(report.toString()) }
            finally { compose.runOnIdle { tts.release() } }
        }
    }
}
