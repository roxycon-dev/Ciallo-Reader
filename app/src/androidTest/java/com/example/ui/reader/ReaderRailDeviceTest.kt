@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui.reader

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import androidx.compose.runtime.mutableStateOf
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
import com.example.ui.pageturn.PageTurnType
import com.example.ui.theme.MyApplicationTheme
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Synthetic offline book in the real reader. Frame samples describe this device and build
 * only; they are never a pass threshold for a particular display rate. */
class ReaderRailDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    // A single performTouchInput(swipeUp) can dispatch the whole synthetic gesture
    // together, yielding as few as two painted frames. Send one event per real vsync
    // through the Activity instead, without blocking the main thread or forcing redraws.
    private fun swipeByFrame(bounds: androidx.compose.ui.geometry.Rect) {
        val activity = compose.activity
        val view = activity.window.decorView
        val complete = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val moves = 48
        val swipe = object : Runnable {
            var step = 0
            var downTime = 0L

            private fun send(action: Int) {
                val now = SystemClock.uptimeMillis()
                if (action == MotionEvent.ACTION_DOWN) downTime = now
                val fraction = step.coerceAtMost(moves) / moves.toFloat()
                val event = MotionEvent.obtain(downTime, now, action, bounds.center.x,
                    bounds.top + bounds.height * (.8f - .6f * fraction), 0)
                try {
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    activity.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }

            fun cancel() {
                view.removeCallbacks(this)
                if (step in 1..moves + 1) send(MotionEvent.ACTION_CANCEL)
            }

            override fun run() {
                try {
                    when (step) {
                        0 -> send(MotionEvent.ACTION_DOWN)
                        in 1..moves -> send(MotionEvent.ACTION_MOVE)
                        else -> send(MotionEvent.ACTION_UP)
                    }
                    if (++step > moves + 1) complete.countDown() else view.postOnAnimation(this)
                } catch (t: Throwable) {
                    failure.set(t)
                    complete.countDown()
                }
            }
        }
        try {
            compose.runOnIdle { view.postOnAnimation(swipe) }
            assertTrue("Timed out while dispatching the chapter swipe", complete.await(15, TimeUnit.SECONDS))
            failure.get()?.let { throw it }
        } finally {
            compose.runOnUiThread { swipe.cancel() }
        }
    }

    @Test fun insertingALongPreviousChapterKeepsTheVisiblePageAndTouchCrossesOnlyOnce() {
        val context = compose.activity.applicationContext
        val prefs = PreferencesManager(context)
        val priorMode = prefs.pageTurnMode
        val tts = TtsManager(context)
        val book = Book(id = 772405, title = "渡口", filePath = "memory", totalChapters = 3,
            currentChapterIndex = 1, scrollOffset = 470)
        val contents = listOf(
            "前章的渡口停着一条船。\n".repeat(22_000),
            (1..64).joinToString("\n") { "中章第 $it 行的正文。" },
            (1..96).joinToString("\n") { "末章第 $it 行的正文。" },
        )
        val chapters = contents.mapIndexed { index, text ->
            Chapter(bookId = book.id, chapterOrder = index, title = "河畔 $index", content = text)
        }
        val available = mutableStateOf(setOf(1, 2))
        val requests = CopyOnWriteArrayList<Int>()
        val progress = CopyOnWriteArrayList<Pair<Int, Int>>()
        val frames = mutableListOf<Long>()
        var missedReports = 0
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, missed ->
            val nanos = frame.getMetric(FrameMetrics.TOTAL_DURATION)
            if (nanos > 0) frames.add(nanos)
            missedReports += missed
        }
        fun rail() = compose.onNode(hasScrollAction() and hasAnyDescendant(
            hasText("行的正文", substring = true)), useUnmergedTree = true)
        fun row(chapter: Int): Int = rail().fetchSemanticsNode().config[SemanticsProperties.IndexForKey](
            chapter.toLong() shl 32)
        fun axis() = rail().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        fun assertAnchor() {
            compose.waitForIdle()
            assertEquals(470f, axis().value(), .1f)
            assertEquals(listOf(1), requests.toList())
            assertTrue("Wrong chapter or offset: $progress", progress.all { it == 1 to 470 })
        }
        var measuring = false
        try {
            prefs.pageTurnMode = PageTurnType.SCROLL.id
            compose.setContent {
                MyApplicationTheme {
                    ReaderScreen(
                        book = book, bookTitle = book.title,
                        chapters = chapters.mapIndexed { n, c ->
                            if (n in available.value) c else c.copy(content = "")
                        },
                        readerLoading = false, loadedChapterIndices = available.value,
                        readerLoadError = null, onRetryLoad = {}, onBack = {},
                        onEnsureChapterLoaded = { _, chapter -> requests += chapter },
                        onUpdateProgress = { _, chapter, offset, _ -> progress += chapter to offset },
                        prefs = prefs, ttsManager = tts, highlights = emptyList(), bookmarks = emptyList(),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                    )
                }
            }
            compose.waitUntil(20_000) { progress.isNotEmpty() }
            compose.waitUntil(20_000) { row(2) > 0 }
            assertAnchor()
            compose.runOnIdle { available.value = setOf(0, 1, 2) }
            // Deliberately move the current key beyond LazyColumn's nearest-keys window.
            compose.waitUntil(30_000) { row(1) >= 150 }
            val insertion = row(1)
            assertAnchor()
            compose.runOnIdle { available.value = setOf(1, 2) }
            compose.waitUntil(20_000) { row(1) == 0 }
            assertAnchor()
            val distance = axis().maxValue() - 400f
            rail().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, distance) }
            compose.waitForIdle()
            compose.runOnIdle {
                compose.activity.window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
                measuring = true
            }
            swipeByFrame(rail().fetchSemanticsNode().boundsInWindow)
            compose.waitUntil(15_000) { requests.lastOrNull() == 2 && progress.lastOrNull()?.first == 2 }
            compose.onNodeWithContentDescription(tr("更多")).assertDoesNotExist()
            compose.onNodeWithContentDescription(tr("正在加载章节")).assertDoesNotExist()
            assertEquals(listOf(1, 2), requests.toList())
            assertTrue(progress.none { it.first == 0 })
            compose.runOnIdle {
                val sample = frames.sorted()
                assertTrue("Insufficient frame samples for a per-frame swipe: $sample", sample.size >= 10)
                fun ms(q: Double) = sample[kotlin.math.ceil(sample.size * q).toInt() - 1] / 1_000_000.0
                Log.i("ReaderRailProbe", "insertedRows=$insertion anchorPx=470 requests=$requests " +
                    "frames=${sample.size} lostCallbacks=$missedReports p50ms=${ms(.50)} p95ms=${ms(.95)}")
            }
        } finally {
            compose.runOnUiThread {
                if (measuring) compose.activity.window.removeOnFrameMetricsAvailableListener(listener)
                tts.release()
                prefs.pageTurnMode = priorMode
            }
        }
    }
}

