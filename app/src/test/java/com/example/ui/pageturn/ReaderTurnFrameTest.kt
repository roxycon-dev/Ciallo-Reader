@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui.pageturn

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.ReaderScreen
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** Drive the Compose clock one frame at a time. Draw only the synthetic test root, never the display. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h640dp-mdpi", application = Application::class)
class ReaderTurnFrameTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var view: View
    private val clock get() = compose.mainClock
    private val root get() = compose.onRoot()
    private val modes = PageTurnType.entries.filterNot { it == PageTurnType.SCROLL }

    private fun pixels(): IntArray = compose.runOnIdle {
        val w = view.width
        val h = view.height
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(bmp))
            // Exclude status/navigation insets. Keep the whole middle band of the page.
            IntArray(w * (h / 2)).also { bmp.getPixels(it, 0, w, 0, h / 4, w, h / 2) }
        } finally { bmp.recycle() }
    }

    @Test fun fadeNeverExposesTheWindowAndResetsAtAnUnchangedKey() {
        val ink = Color(0xFF285544)
        val calls = mutableListOf<Int>()
        compose.setContent {
            view = LocalView.current
            // All pages deliberately have identical ink. A change in the pixel means
            // both faces were translucent and exposed the contrasting test window.
            val page: @Composable () -> Unit = { Box(Modifier.fillMaxSize().background(ink)) }
            Box(Modifier.fillMaxSize().background(Color.Magenta)) {
                PageTurnContainer(
                    PageTurnType.FADE.id, currentContent = page, prevContent = page, nextContent = page,
                    onNextPage = { calls += 1 }, onPrevPage = { calls += -1 },
                    onClickLeft = {}, onClickRight = {}, onClickCenter = {},
                )
            }
        }
        compose.waitForIdle()
        clock.autoAdvance = false
        try {
            for (x in listOf(.9f, .1f)) {
                root.performTouchInput { click(Offset(width * x, centerY)) }
                repeat(26) { step ->
                    clock.advanceTimeByFrame()
                    val band = pixels()
                    assertEquals("tap x=$x, frame $step", ink.toArgb(), band[band.size / 2 + 100])
                }
            }
            assertEquals(listOf(1, -1), calls)
        } finally { clock.autoAdvance = true }
    }

    @Test fun consecutiveTurnsNeverFlashAdjacentOrPreviousPage() {
        val palette = listOf(
            Color(0xFFCC2222), // page 0: red
            Color(0xFF228833), // page 1: green
            Color(0xFF2244CC), // page 2: blue
            Color(0xFFCC9922), // page 3: gold
        )
        val paletteArgb = palette.map { it.toArgb() }
        var mode by mutableStateOf(PageTurnType.SLIDE)
        var pageIndex by mutableIntStateOf(0)
        compose.setContent {
            view = LocalView.current
            key(mode) {
                val cur = pageIndex
                val currentSlot: @Composable () -> Unit = { Box(Modifier.fillMaxSize().background(palette[cur])) }
                val nextSlot: @Composable () -> Unit = { Box(Modifier.fillMaxSize().background(palette[(cur + 1).coerceAtMost(palette.lastIndex)])) }
                val prevSlot: @Composable () -> Unit = { Box(Modifier.fillMaxSize().background(palette[(cur - 1).coerceAtLeast(0)])) }
                val onNext = { if (pageIndex < palette.lastIndex) pageIndex++ }
                val onPrev = { if (pageIndex > 0) pageIndex-- }
                if (mode == PageTurnType.SIMULATE) {
                    PageCurlReaderContainer(
                        currentContent = currentSlot,
                        nextContent = nextSlot,
                        prevContent = prevSlot,
                        onNextPage = onNext,
                        onPrevPage = onPrev,
                        onClickCenter = {},
                        menuVisible = false,
                        pageKey = cur,
                    )
                } else {
                    PageTurnContainer(
                        pageTurnMode = mode.id,
                        currentContent = currentSlot,
                        nextContent = nextSlot,
                        prevContent = prevSlot,
                        onNextPage = onNext,
                        onPrevPage = onPrev,
                        onClickCenter = {},
                        onClickLeft = onPrev,
                        onClickRight = onNext,
                        pageKey = cur,
                    )
                }
            }
        }
        val errors = mutableListOf<String>()
        for (type in modes) {
            compose.runOnIdle {
                mode = type
                pageIndex = 0
            }
            compose.waitForIdle()
            clock.autoAdvance = false
            try {
                // Sequence: 0->1 (tap), 1->2 (swipe), 2->1 (tap), 1->0 (swipe)
                val steps = listOf(
                    Triple(true, false, 0 to 1),
                    Triple(true, true, 1 to 2),
                    Triple(false, false, 2 to 1),
                    Triple(false, true, 1 to 0),
                )
                for ((forward, swipe, pair) in steps) {
                    val (from, to) = pair
                    val forbidden = palette.indices.filter { it != from && it != to }
                    val label = "$type ${if (swipe) "swipe" else "tap"} $from->$to"
                    val samples = mutableListOf<Int>()
                    fun sample() {
                        clock.advanceTimeByFrame()
                        val band = pixels()
                        val centerPx = band[band.size / 2]
                        samples += centerPx
                        // Neither the page-after-next (from+2) nor any unrelated page may ever flash.
                        for (bad in forbidden) {
                            val badArgb = paletteArgb[bad]
                            if (centerPx == badArgb) {
                                errors += "$label flashed forbidden page $bad on frame ${samples.lastIndex}"
                            }
                        }
                    }
                    val x = if (forward) .86f else .14f
                    if (swipe) {
                        root.performTouchInput { down(Offset(width * x, centerY)) }
                        repeat(6) {
                            root.performTouchInput { moveBy(Offset(width * (if (forward) -.1f else .1f), 0f), 16L) }
                            sample()
                        }
                        root.performTouchInput { up() }
                    } else {
                        root.performTouchInput { click(Offset(width * x, centerY)) }
                    }
                    repeat(42) { sample() }
                    val targetArgb = paletteArgb[to]
                    val sourceArgb = paletteArgb[from]
                    assertEquals("$label final page index", to, pageIndex)
                    assertEquals("$label final pixel should be target page $to", targetArgb, samples.last())
                    val firstTarget = samples.indexOf(targetArgb)
                    assertTrue("$label never reached target color", firstTarget >= 0)
                    // Once target page is shown at center, it must NEVER revert to source or flash another page.
                    for (i in firstTarget until samples.size) {
                        if (samples[i] == sourceArgb) {
                            errors += "$label reverted to old page $from at frame $i after reaching $to at frame $firstTarget"
                        } else if (samples[i] != targetArgb) {
                            errors += "$label jumped to ${Integer.toHexString(samples[i])} at frame $i after reaching $to at frame $firstTarget"
                        }
                    }
                }
            } finally { clock.autoAdvance = true }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun sameChapterTurns() = exercise(acrossChapters = false)
    @Test fun cachedChapterTurnsWithReducedMotion() = exercise(acrossChapters = true)

    private fun exercise(acrossChapters: Boolean) {
        val book = Book(id = 719, title = "Frame test", filePath = "memory",
            totalChapters = if (acrossChapters) 2 else 1)
        val chapters = List(book.totalChapters) { number ->
            val lines = if (acrossChapters) 10 else 65
            Chapter(bookId = book.id, chapterOrder = number, title = "Opening $number",
                content = (1..lines).joinToString("\n") {
                    if (number == 0) "Line $it | the river flows." else "Tides $it | boats return."
                })
        }
        var mode by mutableStateOf(PageTurnType.SIMULATE)
        var theme by mutableIntStateOf(1)
        var minimal by mutableStateOf(false)
        compose.setContent {
            view = LocalView.current
            val context = LocalContext.current
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            key(mode, theme, minimal) {
                val prefs = remember {
                    PreferencesManager(context).apply {
                        pageTurnMode = mode.id
                        readerTheme = theme
                        showOverlayHeaderFooter = false
                    }
                }
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalRenderQuality provides if (minimal) RenderQuality.MINIMAL else RenderQuality.HIGH,
                        LocalReduceMotion provides (minimal || acrossChapters)
                    ) {
                        ReaderScreen(
                            book = book, bookTitle = book.title, chapters = chapters,
                            readerLoading = false, loadedChapterIndices = chapters.indices.toSet(), readerLoadError = null,
                            onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                            onUpdateProgress = { _, _, _, _ -> }, prefs = prefs, ttsManager = tts,
                            highlights = emptyList(), bookmarks = emptyList(),
                            onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                            onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                            searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                        )
                    }
                }
            }
        }
        val errors = mutableListOf<String>()
        fun turn(forward: Boolean, swipe: Boolean, interrupt: Boolean = false): IntArray {
            val label = "$mode theme=$theme minimal=$minimal forward=$forward swipe=$swipe interrupt=$interrupt"
            val before = pixels()
            val sourceDistance = mutableListOf<Int>()
            val dark = theme == 3
            val ink = mutableListOf<Int>()
            val white = mutableListOf<Int>()
            val fingerprints = mutableListOf<Int>()
            fun capture() {
                clock.advanceTimeByFrame()
                val frame = pixels()
                var changed = 0
                var strokes = 0
                var blanks = 0
                for (i in frame.indices step 2) {
                    val g = frame[i] ushr 8 and 255
                    if (abs(g - (before[i] ushr 8 and 255)) > 40) changed++
                    if (if (dark) g > 75 else g < 170) strokes++
                    if (g > 252) blanks++
                }
                fingerprints += frame.contentHashCode()
                sourceDistance += changed
                ink += strokes
                white += blanks
            }
            val x = if (forward) .86f else .14f
            fun tap() = root.performTouchInput { click(Offset(width * x, centerY)) }
            if (swipe) {
                root.performTouchInput { down(Offset(width * x, centerY)) }
                repeat(6) {
                    root.performTouchInput { moveBy(Offset(width * (if (forward) -.1f else .1f), 0f), 16L) }
                    capture()
                }
                root.performTouchInput { up() }
            } else {
                tap()
                if (interrupt) {
                    repeat(9) { capture() }
                    tap()
                }
            }
            repeat(if (minimal) 5 else 42) { capture() }
            // A reverse-to-source frame can still contain normal ink on normal paper.
            // Check it independently of whiteouts and of the final navigation result.
            assertTrue("$label lost text or paper: $ink", ink.min() > 120 && ink.max() < before.size / 4)
            assertTrue("$label white: $white", white.max() < before.size / 10)
            assertTrue("$label did not turn: $sourceDistance", sourceDistance.last() > 1000)
            val firstMotion = sourceDistance.indexOfFirst { it > 200 }
            val settled = fingerprints.last()
            val firstSettled = fingerprints.indexOf(settled)
            val returns = sourceDistance.drop(firstMotion.coerceAtLeast(0)).count { it <= 40 }
            println("$label frames=${ink.size} minInk=${ink.min()} maxWhite=${white.max()} returns=$returns")
            if (firstMotion < 0 || returns != 0)
                errors += "$label returned to old page: $sourceDistance"
            if (fingerprints.drop(firstSettled).any { it != settled })
                errors += "$label changed after reaching destination: $sourceDistance"
            return pixels()
        }
        val themes = if (acrossChapters) listOf(3) else listOf(1, 3)
        for (tint in themes) for ((index, type) in (modes + PageTurnType.SIMULATE).withIndex()) {
            compose.runOnIdle {
                mode = type
                theme = tint
                minimal = index == modes.size
            }
            // Pagination runs on Dispatchers.Default, not on the test frame clock.
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Line 1 |", substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            clock.advanceTimeBy(1050)
            compose.waitForIdle()
            val initial = pixels()
            clock.autoAdvance = false
            try {
                val second = turn(forward = true, swipe = false)
                val returned = turn(forward = false, swipe = true)
                assertArrayEquals("$type swiped back to a different page", initial, returned)
                if (!acrossChapters) {
                    assertArrayEquals("$type swipe skipped a page", second, turn(forward = true, swipe = true))
                    assertArrayEquals("$type tap back changed the offset", initial, turn(forward = false, swipe = false))
                    if (!minimal && tint == 1) {
                        assertArrayEquals("$type interrupted tap landed on a different page",
                            second, turn(forward = true, swipe = false, interrupt = true))
                    }
                }
            } finally { clock.autoAdvance = true }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }
}
