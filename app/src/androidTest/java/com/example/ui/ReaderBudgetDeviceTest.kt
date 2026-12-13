@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.comic.*
import com.example.ui.pageturn.PageTurnType
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Use a class filter for targeted instrumentation. No real books, credentials,
 * network, force-GC, or fixed wall-clock performance assertions. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 28)
@androidx.annotation.RequiresApi(28)
class ReaderBudgetDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private fun pssKiB() = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss

    /** Run installation/teardown on main. Log app frames and call sites only. */
    private class Probe(private val window: Window) {
        private val previous = StrictMode.getThreadPolicy()
        private val samples = mutableListOf<Long>()
        private val disk = mutableMapOf<String, Int>()
        private var dropped = 0
        private var turning = false
        private val frames = Window.OnFrameMetricsAvailableListener { _, frame, lost ->
            if (turning) {
                val duration = frame.getMetric(FrameMetrics.TOTAL_DURATION)
                if (duration > 0) samples += duration
                dropped += lost
            }
        }
        init {
            val handler = Handler(Looper.getMainLooper())
            window.addOnFrameMetricsAvailableListener(frames, handler)
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder(previous)
                .detectDiskReads().detectDiskWrites()
                .penaltyListener({ handler.post(it) }) { violation ->
                    val call = violation.stackTrace.firstOrNull { it.className.startsWith("com.example.") }
                    val key = violation.javaClass.simpleName + ":" + (call?.let {
                        it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber
                    } ?: "framework")
                    disk[key] = (disk[key] ?: 0) + 1
                }.build())
        }
        fun begin() { turning = true }
        fun end() { turning = false }
        fun close(name: String) {
            StrictMode.setThreadPolicy(previous)
            window.removeOnFrameMetricsAvailableListener(frames)
            val sorted = samples.sorted()
            fun at(quantile: Double) = sorted.getOrNull(kotlin.math.ceil(sorted.size * quantile).toInt() - 1)
                ?.let { it / 1_000_000.0 }
            Log.i("ReaderBudget", "$name frames=${sorted.size} lostCallbacks=$dropped " +
                "p50ms=${at(.50)} p95ms=${at(.95)} disk=${disk.values.sum()} " +
                "sites=${disk.entries.sortedByDescending { it.value }.take(12)}")
        }
    }

    private fun advance() {
        compose.onRoot().performTouchInput { swipeLeft(durationMillis = 220) }
        compose.waitForIdle()
    }

    @Test fun comicVolumeOpensTurnsAndCanReenter() {
        val context = compose.activity.applicationContext
        val key = "budget-" + UUID.randomUUID()
        val folder = File(context.cacheDir, key)
        assertTrue(folder.mkdir())
        val store = ComicSettingsStore(context)
        val shown = mutableStateOf(false)
        val current = AtomicInteger(-1)
        val files = List(640) { File(folder, "p$it.jpg") }
        var probe: Probe? = null
        try {
            val bitmap = Bitmap.createBitmap(720, 1080, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 82f }
                files.forEachIndexed { i, file ->
                    canvas.drawColor(android.graphics.Color.rgb(160 + i % 80, 190, 220))
                    canvas.drawText("Page $i", 70f, 380f, paint)
                    file.outputStream().buffered().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it)) }
                }
            } finally { bitmap.recycle() }
            val pages = files.mapIndexed { i, file -> ComicPageRef.Local("$key:$i", file.absolutePath) }
            store.saveBookConfig(key, ComicReaderConfig(mode = ComicMode.SINGLE,
                direction = ComicDirection.LTR, pageAnim = ComicPageAnim.SLIDE, fit = ComicFit.FIT_PAGE))
            compose.setContent {
                MyApplicationTheme {
                    if (shown.value) ComicReaderCore(
                        pages, "Reader budget", null, key, initialPage = 0,
                        onPagePosition = { page, _ -> current.set(page) }, onExit = {}
                    )
                }
            }
            compose.runOnIdle { probe = Probe(compose.activity.window) }
            val initial = pssKiB()
            val opened = mutableListOf<Int>()
            val closed = mutableListOf<Int>()
            var peak = initial
            val start = SystemClock.elapsedRealtime()
            repeat(3) { cycle ->
                current.set(-1)
                compose.runOnIdle { shown.value = true }
                compose.waitUntil(20_000) { current.get() >= 0 }
                compose.waitForIdle()
                opened += pssKiB()
                peak = maxOf(peak, opened.last())
                if (cycle == 0) {
                    assertEquals(0, current.get())
                    compose.onRoot().performTouchInput { click(center) }
                    compose.waitForIdle()
                    compose.runOnIdle { probe?.begin() }
                    repeat(8) { index ->
                        advance()
                        compose.waitUntil(8_000) { current.get() == index + 1 }
                        peak = maxOf(peak, pssKiB())
                    }
                    compose.runOnIdle { probe?.end() }
                    assertEquals(8, current.get())
                }
                compose.runOnIdle { shown.value = false }
                compose.waitForIdle()
                closed += pssKiB()
                peak = maxOf(peak, closed.last())
            }
            Log.i("ReaderBudget", "comic pages=640 jpeg=720x1080 turns=8 cycles=3 " +
                "ms=${SystemClock.elapsedRealtime() - start} initialKiB=$initial sampleMaxKiB=$peak " +
                "openedKiB=$opened closedKiB=$closed")
        } finally {
            compose.runOnUiThread { probe?.close("comic"); shown.value = false }
            store.clearBookConfig(key)
            files.forEach { it.delete() }
            folder.delete()
        }
    }

    @Test fun novelAdvancesThroughRealReaderWithIncreasingOffsets() {
        val context = compose.activity.applicationContext
        val prefs = PreferencesManager(context)
        val previous = prefs.pageTurnMode
        val tts = TtsManager(context)
        val offset = AtomicInteger(-1)
        val text = (1..900).joinToString("\n") { "第 $it 段。书架旁边的长椅上有一本练习本，穿过落地窗的阳光照亮了书页。" }
        val book = Book(id = 7324601, title = "Reader budget", filePath = "")
        val chapter = Chapter(bookId = book.id, chapterOrder = 0, title = "One", content = text)
        var probe: Probe? = null
        try {
            prefs.pageTurnMode = PageTurnType.SLIDE.id
            compose.runOnUiThread { probe = Probe(compose.activity.window) }
            compose.setContent {
                MyApplicationTheme {
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = listOf(chapter),
                        readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                        onUpdateProgress = { _, _, value, _ -> offset.set(value) }, prefs = prefs, ttsManager = tts,
                        highlights = emptyList(), bookmarks = emptyList(),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {}
                    )
                }
            }
            compose.waitUntil(20_000) {
                offset.get() >= 0 &&
                    compose.onAllNodesWithText("书架旁边的长椅", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            compose.runOnIdle { probe?.begin() }
            val positions = mutableListOf(offset.get())
            repeat(8) {
                val before = offset.get()
                // Match the production reader's right-edge tap; the comic benchmark still swipes.
                compose.onRoot().performTouchInput {
                    click(androidx.compose.ui.geometry.Offset(center.x * 1.64f, center.y * 1.10f))
                }
                compose.waitUntil(8_000) { offset.get() > before }
                compose.waitForIdle()
                positions += offset.get()
            }
            compose.runOnIdle { probe?.end() }
            assertTrue(positions.zipWithNext().all { it.second > it.first })
            Log.i("ReaderBudget", "novel turns=8 offsets=$positions")
        } finally {
            compose.runOnUiThread {
                probe?.close("novel")
                tts.release()
                prefs.pageTurnMode = previous
            }
        }
    }
}
