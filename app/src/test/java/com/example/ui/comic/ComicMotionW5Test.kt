package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Window pixels, not generated sample artwork or a separate model of the transitions. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w600dp-h880dp-mdpi")
class ComicMotionW5Test {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private fun <T> frame(name: String, inspect: (Bitmap) -> T): T = compose.runOnIdle {
        val host = compose.activity.window.decorView
        val pixels = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
        try {
            host.draw(Canvas(pixels))
            val folder = File("build/reports/crystal-comic-motion").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { pixels.compress(Bitmap.CompressFormat.PNG, 100, it) }
            inspect(pixels)
        } finally { pixels.recycle() }
    }

    @Test fun spotlightCutsOutTheMovingFrameButDimsOutsideAndClearsOnExit() {
        val zoom = ComicZoomState()
        val a = ComicPanelFocus(Rect(32f, 140f, 160f, 400f), 15f, 1f, 0, 6)
        val b = ComicPanelFocus(Rect(180f, 240f, 344f, 480f), 11f, 1f, 1, 6)
        zoom.panels.focus = a
        compose.setContent {
            Box(Modifier.size(360.dp, 520.dp).background(UiColor.White)) {
                ComicPanelSpotlight(zoom)
            }
        }
        compose.onNodeWithText("01 / 06").assertIsDisplayed()
        for (i in 0..2) {
            val focus = comicPanelFocusAt(a, b, .5f * i)!!
            compose.runOnIdle { zoom.panels.focus = focus }
            frame("spotlight-$i") { pixels ->
                val y = focus.frame.center.y.toInt()
                val left = focus.frame.left.toInt()
                val right = focus.frame.right.toInt()
                assertTrue(Color.red(pixels.getPixel(left + 6, y)) > 245)
                assertTrue(Color.red(pixels.getPixel(right - 6, y)) > 245)
                assertTrue(Color.red(pixels.getPixel(left - 6, y)) in 90..125)
                assertTrue(Color.red(pixels.getPixel(right + 6, y)) in 90..125)
            }
        }
        compose.onNodeWithText("02 / 06").assertIsDisplayed()
        compose.runOnIdle { zoom.panels.focus = null }
        compose.onNodeWithText("02 / 06").assertDoesNotExist()
        frame("spotlight-released") { assertEquals(Color.WHITE, it.getPixel(32, 260)) }
    }

    @Test fun plusOneCarriesTheSharedGreenPageAcrossTheSpineInsteadOfFlashingIt() {
        val refs = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.MAGENTA, Color.CYAN)
            .mapIndexed { i, color ->
                val file = File(compose.activity.cacheDir, "synthetic-$i.png")
                val b = Bitmap.createBitmap(180, 300, Bitmap.Config.ARGB_8888)
                b.eraseColor(color)
                file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                b.recycle()
                ComicPageRef.Local("pair-$i", file.absolutePath)
            }
        val key = "w5-pair-motion"
        ComicSettingsStore(compose.activity).saveBookConfig(key, ComicReaderConfig(
            mode = ComicMode.DOUBLE, pageAnim = ComicPageAnim.NONE, direction = ComicDirection.LTR,
            fit = ComicFit.FIT_PAGE, doubleGapDp = 0f, doubleFirstAlone = false))
        val positions = mutableListOf<Int>()
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides false,
                LocalRenderQuality provides RenderQuality.HIGH) {
                MaterialTheme {
                    ComicReaderCore(refs, "合成", null, key, 0,
                        onPageChanged = { index, _ -> positions.add(index) }, onExit = {})
                }
            }
        }
        fun loaded(page: Int) = compose.onAllNodesWithContentDescription("第 $page 页")
            .fetchSemanticsNodes().any { it.boundsInRoot.width > 1 && it.boundsInRoot.height > 1 }
        compose.waitUntil(10_000) { positions.lastOrNull() == 0 && loaded(1) && loaded(2) }
        compose.waitForIdle()
        fun greenPosition(stage: String): Float = frame(stage) { b ->
            val xs = (0 until b.width).filter {
                val p = b.getPixel(it, b.height / 2)
                Color.green(p) > 165 && Color.red(p) < 85 && Color.blue(p) < 85
            }
            assertTrue("$stage lost the shared leaf (${xs.size} green columns)", xs.size > b.width / 4)
            xs.average().toFloat() / b.width
        }
        val before = greenPosition("before-pair")
        assertTrue(before > .65f)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("错页微调 +1").performClick()
        val samples = mutableListOf<Float>()
        repeat(10) { i ->
            compose.mainClock.advanceTimeBy(32)
            samples += greenPosition("pair-$i")
        }
        compose.mainClock.autoAdvance = true
        compose.waitUntil(8_000) { positions.lastOrNull() == 1 && loaded(2) && loaded(3) }
        assertTrue("hard cut: $samples", samples.any { it in .36f.. .64f })
        assertTrue("wrong direction: $samples", samples.zipWithNext().all { (x, y) -> y <= x + .02f })
        assertTrue(greenPosition("after-pair") < .35f)
    }

    @Test fun physicalFilmGateTravelsWithTouchWhileTheWidthMorphsAndThePerforationsRoll() {
        val loader = ComicPageLoader(compose.activity)
        val config = ComicReaderConfig(fit = ComicFit.FIT_PAGE)
        val book = ComicBookState()
        val slots = List(4) { i ->
            ComicSlot(ComicPageRef.Local("film-$i", "/unused/$i"), i).also { slot ->
                val b = Bitmap.createBitmap(60, 100, Bitmap.Config.ARGB_8888)
                b.eraseColor(Color.rgb(65 + 7 * i, 100 + 4 * i, 120 + 5 * i))
                loader.putProcessedForTest(slotCacheKey(slot, config, book), b)
            }
        }
        val graph = ComicFilmTravel().apply {
            x = 180f
            rootCenter = 180f
            rootBottom = 600f
            trackCenterY = 535f
        }
        var wide by mutableStateOf(false)
        try {
            compose.setContent {
                CompositionLocalProvider(LocalReduceMotion provides false,
                    LocalRenderQuality provides RenderQuality.HIGH) {
                    Box(Modifier.size(360.dp, 600.dp).background(UiColor.White)) {
                        val pair = if (wide) slots.slice(1..2) else listOf(slots[1])
                        val film = ComicFilmWindow(slots.first(), pair, slots.last(), ComicSpread(1, pair))
                        ComicFilmStrip(film, loader, config, book, UiColor.Black, 100,
                            reverse = false, fraction = { .5f }, travel = graph)
                    }
                }
            }
            compose.waitForIdle()
            fun profile(b: Bitmap): IntRange {
                val y = 415
                val ink = (0 until 360).filter { Color.red(b.getPixel(it, y)) < 160 }
                return ink.first()..ink.last()
            }
            val narrow = frame("film-single", ::profile)
            assertTrue("single width = $narrow", narrow.count() in 161..171)
            val original = frame("film-rest") { b ->
                val y = (250..450).first { Color.red(b.getPixel(180, it)) < 100 } + 4
                y to (120..230).map { Color.red(b.getPixel(it, y)) }
            }
            compose.runOnIdle { graph.delta = 4.5f }
            frame("film-half-pitch") { b ->
                val changed = (120..230).map { Color.red(b.getPixel(it, original.first)) }
                assertTrue(original.second.zip(changed).count { (a, c) -> kotlin.math.abs(a - c) > 25 } > 48)
            }
            compose.mainClock.autoAdvance = false
            compose.runOnIdle { wide = true }
            // BoxWithConstraints starts its gate spring in the next *layout*
            // pass. Advance Android draws between clock ticks; jumping straight
            // to 80ms in a single call can still capture the unchanged old gate.
            val widths = List(14) { i ->
                compose.mainClock.advanceTimeBy(32)
                frame("film-transition-$i", ::profile).count()
            }
            compose.mainClock.advanceTimeBy(400)
            val full = frame("film-double", ::profile)
            assertTrue("double width = $full", full.count() in 241..251)
            assertTrue("gate skipped intermediate widths: $widths",
                widths.distinct().count { it in (narrow.count() + 1) until full.count() } >= 2)
            compose.runOnIdle { graph.x = 216f }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            val right = frame("film-follow", ::profile)
            assertEquals(36, right.first - full.first)
        } finally {
            compose.mainClock.autoAdvance = true
            loader.shutdown()
        }
    }

    @Test fun onlyAnotherFingerMovementMayReverseTheChapterLabel() {
        val travel = com.example.ui.feedback.GestureTravel(
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        ) { false }
        val pull = ComicChapterMotion(travel)
        for (sign in listOf(-1f, 1f)) {
            pull.follow(190f * sign)
            assertEquals(190f * sign, pull.labelValue, 0f)
            // Model the shared spring's first overshoot, then an actual reversal.
            travel.follow(-7f * sign)
            assertEquals(-7f * sign, pull.value, 0f)
            assertEquals(0f, pull.labelValue, 0f)
            pull.follow(-7f * sign)
            assertEquals(-7f * sign, pull.labelValue, 0f)
        }
    }

    @Test fun nativeCurlFeedsTheSameChapterPillAndDoesNotDeferSideTaps() {
        val view = ComicCurlView(compose.activity)
        val host = compose.activity.window.decorView
        val cfg = ComicReaderConfig(direction = ComicDirection.LTR)
        val actions = mutableListOf<Boolean>()
        var taps = 0
        view.layout(0, 0, 360, 600)
        view.doubleTapZoomEnabled = true
        view.isImmediateTurn = { x, y -> comicImmediateTurn(Offset(x, y), Size(360f, 600f), cfg, false) }
        view.onQuickTap = { _, _ -> taps++ }
        view.forwardSign = -1f
        view.isAtForwardEdge = { true }
        view.isAtBackwardEdge = { false }
        view.hasChapterEdge = { next -> next }
        view.onChapterEdge = { actions.add(it) }
        compose.setContent {
            val travel = rememberComicChapterMotion()
            SideEffect { view.chapterTravel = travel }
            MaterialTheme { ComicChapterPill(travel, ComicDirection.LTR, null, "第七话 远帆") }
        }
        var now = SystemClock.uptimeMillis()
        var started = now
        fun touch(action: Int, x: Float) {
            now += 35
            if (action == MotionEvent.ACTION_DOWN) started = now
            val e = MotionEvent.obtain(started, now, action, x, 300f, 0)
            try { assertTrue(view.onTouch(host, e)) } finally { e.recycle() }
        }
        compose.runOnIdle {
            repeat(2) {
                touch(MotionEvent.ACTION_DOWN, 310f)
                touch(MotionEvent.ACTION_UP, 310f)
                assertEquals(it + 1, taps)
            }
        }
        for (finish in listOf(MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP)) {
            compose.runOnIdle {
                touch(MotionEvent.ACTION_DOWN, 190f)
                touch(MotionEvent.ACTION_MOVE, 95f)
                assertEquals(-95f, view.chapterTravel!!.value, .01f)
                assertTrue(actions.isEmpty())
            }
            compose.onNodeWithText("第七话 远帆", substring = true).assertIsDisplayed()
            compose.runOnIdle { touch(finish, 95f) }
            compose.waitForIdle()
            compose.onNodeWithText("第七话 远帆", substring = true).assertDoesNotExist()
            assertEquals(if (finish == MotionEvent.ACTION_CANCEL) emptyList<Boolean>() else listOf(true), actions)
        }
    }
}
