package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.FoldPose
import com.example.ui.wenku.FoldPosture
import com.example.ui.wenku.LocalFoldPosture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w600dp-h880dp-mdpi")
class ComicPanelEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()
    private val page = ComicSlot(ComicPageRef.Local("guide-1", "/unused/1"), 0)
    private val other = ComicSlot(ComicPageRef.Local("guide-2", "/unused/2"), 1)
    private val book = ComicBookState()
    private val zoom = ComicZoomState()
    private var config by mutableStateOf(ComicReaderConfig(fit = ComicFit.FIT_PAGE, direction = ComicDirection.LTR))
    private var fallback = 0
    private var isCurrent by mutableStateOf(true)
    private val stage get() = compose.onNodeWithTag("page")
    private val gestures = ComicGestureCallbacks({ _, _ -> fallback++ }, {}, {}, {})

    private fun bitmap(w: Int = 180, h: Int = 260, color: Int = Color.WHITE) =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun image(): Bitmap = bitmap().also { bitmap ->
        val canvas = Canvas(bitmap)
        val paint = Paint()
        for ((n, color) in listOf(Color.RED, Color.BLUE, Color.GREEN, Color.MAGENTA).withIndex()) {
            val l = if (n % 2 == 0) 6f else 94f
            val t = if (n < 2) 8f else 134f
            paint.color = color
            canvas.drawRect(l, t, l + 80f, t + 118f, paint)
        }
    }

    private fun <T> frame(name: String, inspect: (Bitmap) -> T): T = compose.runOnIdle {
        val view = compose.activity.window.decorView
        val bmp = bitmap(view.width, view.height)
        try {
            view.draw(Canvas(bmp))
            val folder = File("build/reports/crystal-panels").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            inspect(bmp)
        } finally { bmp.recycle() }
    }

    private fun show(loader: ComicPageLoader, reduced: Boolean = false) {
        loader.putProcessedForTest(slotCacheKey(page, config, book), image())
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides reduced) {
                Box(Modifier.requiredSize(360.dp, 520.dp).background(UiColor.Black).testTag("page")
                    .comicZoomable(zoom, config, gestures)) {
                    SinglePageContent(page, config, loader, book, zoom, {}, isCurrent)
                }
            }
        }
        compose.waitUntil(8_000) { zoom.panels.frames.size == 4 }
    }

    private fun double(point: Offset) {
        stage.performTouchInput {
            down(point); advanceEventTime(19); up()
            advanceEventTime(75)
            down(point); advanceEventTime(20); up()
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(350)
        compose.waitForIdle()
    }

    private fun tap(point: Offset) {
        stage.performTouchInput { advanceEventTime(400); click(point) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(620)
        compose.waitForIdle()
    }

    @Test fun realPageDoubleTapFitsThenSideTapsCruiseWithoutTurningThePage() {
        val loader = ComicPageLoader(compose.activity)
        try {
            show(loader)
            val first = zoom.panels.frames[0]
            frame("page") { assertTrue(it.width > 0) }
            double(first.center)
            assertEquals(0, zoom.panels.current)
            assertEquals(minOf(360f * .95f / first.width, 520f * .95f / first.height), zoom.scale, .015f)
            assertTrue(zoom.offsetX > 0f && zoom.offsetY > 0f)
            frame("panel-1") { assertEquals(Color.RED, it.getPixel(175, 250)) }
            tap(Offset(335f, 245f))
            assertEquals(1, zoom.panels.current)
            assertTrue(zoom.offsetX < 0f && zoom.offsetY > 0f)
            frame("panel-2") { assertEquals(Color.BLUE, it.getPixel(175, 250)) }
            tap(Offset(332f, 245f))
            assertEquals(2, zoom.panels.current)
            assertTrue(zoom.offsetX > 0f && zoom.offsetY < 0f)
            tap(Offset(19f, 245f))
            assertEquals(1, zoom.panels.current)
            assertEquals(0, fallback)
            tap(Offset(172f, 245f))
            assertEquals(1, fallback)
            assertEquals(1, zoom.panels.current)
            double(Offset(260f, 280f))
            assertEquals(-1, zoom.panels.current)
            assertEquals(1f, zoom.scale, .001f)
            assertEquals(0f, zoom.offsetX, .001f)
        } finally { loader.shutdown() }
    }

    @Test fun rtlCustomZonesCancellationAndPageReplacementKeepPriorityOverTheTour() {
        config = config.copy(direction = ComicDirection.RTL)
        val loader = ComicPageLoader(compose.activity)
        try {
            show(loader, reduced = true)
            assertTrue(zoom.panels.frames.first().center.x > 180f)
            double(zoom.panels.frames.first().center)
            assertEquals(0, zoom.panels.current)
            tap(Offset(30f, 260f))
            assertEquals(1, zoom.panels.current)
            assertTrue(zoom.offsetX > 0f)
            compose.runOnIdle { config = config.copy(gestureTapRight = ComicGestureAction.SETTINGS) }
            tap(Offset(30f, 260f))
            assertEquals(1, fallback)
            assertEquals(1, zoom.panels.current)
            stage.performTouchInput { down(Offset(325f, 260f)); cancel() }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(700)
            assertEquals(1, fallback)
            assertEquals(1, zoom.panels.current)
            compose.runOnIdle { isCurrent = false }
            compose.waitForIdle()
            assertTrue(zoom.panels.frames.isEmpty())
            assertEquals(-1, zoom.panels.current)
            assertEquals(1f, zoom.scale, .001f)
        } finally { loader.shutdown() }
    }

    @Test fun gutterMissKeepsOrdinaryZoomAndDirectManipulationReleasesThePanel() {
        val loader = ComicPageLoader(compose.activity)
        try {
            show(loader)
            val expected = zoom.nextStepScale()
            double(Offset(180f, 260f))
            assertEquals(-1, zoom.panels.current)
            assertEquals(expected, zoom.scale, .01f)
            compose.runOnIdle { zoom.snapReset() }
            double(zoom.panels.frames.first().center)
            assertEquals(0, zoom.panels.current)
            stage.performTouchInput {
                down(0, Offset(150f, 220f)); down(1, Offset(210f, 270f))
                moveTo(0, Offset(110f, 180f), 40); moveTo(1, Offset(250f, 310f), 40)
                up(1); up(0)
            }
            compose.waitForIdle()
            assertEquals(-1, zoom.panels.current)
            assertTrue(zoom.scale > 1.1f)
            assertEquals(0, fallback)
            compose.runOnIdle { config = config.copy(doubleTapZoom = false) }
            compose.waitForIdle()
            assertTrue(zoom.panels.frames.isEmpty())
        } finally { loader.shutdown() }
    }


    @Test fun curlViewCommitsOnlyAfterSecondUpAndQuickZoomTakesOverBeforeRelease() {
        val loader = ComicPageLoader(compose.activity)
        try {
            val spread = ComicSpread(0, listOf(page))
            val layout = ComicLayout(listOf(spread), mapOf(0 to 0))
            loader.putProcessedForTest(slotCacheKey(page, config, book), image())
            compose.setContent {
                Box(Modifier.requiredSize(360.dp, 520.dp)) {
                    ComicCurlStaticLayer(layout, config, loader, book, 0, 0, zoom, 1f,
                        onBitmapShown = {}, onRectsChanged = {})
                }
            }
            compose.waitUntil(8_000) { zoom.panels.frames.size == 4 }
            val scope = CoroutineScope(Dispatchers.Main.immediate)
            val starts = mutableListOf<String>()
            val viewport = Size(360f, 520f)
            val view = ComicCurlView(compose.activity).apply {
                layout(0, 0, 360, 520)
                doubleTapZoomEnabled = true
                hasPanelTour = { zoom.panels.frames.isNotEmpty() }
                isZoomed = { zoom.isZoomed }
                onZoomStart = { kind, x, y ->
                    starts.add(kind)
                    if (kind == "double") assertTrue(zoom.panelTap(
                        scope, Offset(x, y), viewport, config, double = true, immediate = true))
                }
                onQuickTap = { x, y ->
                    if (!zoom.panelTap(scope, Offset(x, y), viewport, config, double = false, immediate = true)) fallback++
                }
            }
            var now = SystemClock.uptimeMillis()
            var start = now
            fun event(action: Int, x: Float = 85f, y: Float = 92f) {
                now += 25
                if (action == MotionEvent.ACTION_DOWN) start = now
                val e = MotionEvent.obtain(start, now, action, x, y, 0)
                try {
                    // The native view delegates timers to the supplied, attached host.
                    assertTrue(view.onTouch(compose.activity.window.decorView, e))
                } finally { e.recycle() }
            }
            fun secondDown() {
                event(MotionEvent.ACTION_DOWN)
                event(MotionEvent.ACTION_UP)
                event(MotionEvent.ACTION_DOWN)
            }
            compose.runOnIdle {
                secondDown()
                event(MotionEvent.ACTION_CANCEL)
                assertTrue(starts.isEmpty())
                assertEquals(-1, zoom.panels.current)
                secondDown()
                event(MotionEvent.ACTION_MOVE, y = 153f)
                event(MotionEvent.ACTION_UP, y = 153f)
                assertEquals(listOf("quick"), starts)
                assertEquals(-1, zoom.panels.current)
                secondDown()
                event(MotionEvent.ACTION_MOVE, y = 93f)
                assertEquals(listOf("quick"), starts)
                assertEquals(-1, zoom.panels.current)
                event(MotionEvent.ACTION_UP)
                assertEquals(listOf("quick", "double"), starts)
                assertEquals(0, zoom.panels.current)
                event(MotionEvent.ACTION_DOWN, 335f, 245f)
                event(MotionEvent.ACTION_UP, 335f, 245f)
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(380, java.util.concurrent.TimeUnit.MILLISECONDS)
            compose.waitForIdle()
            assertEquals(1, zoom.panels.current)
            assertEquals(0, fallback)
            frame("native-panel-2") { assertEquals(Color.BLUE, it.getPixel(175, 250)) }
        } finally { loader.shutdown() }
    }


    @Test fun anOldSecondDownCannotResumeTheTourOrFallBackToOrdinaryZoomAfterPageReplacement() {
        val loader = ComicPageLoader(compose.activity)
        try {
            show(loader)
            for (restoreBeforeUp in listOf(false, true)) {
                compose.waitUntil(8_000) { zoom.panels.frames.size == 4 }
                val point = zoom.panels.frames.first().center
                stage.performTouchInput {
                    advanceEventTime(400)
                    down(point); advanceEventTime(21); up()
                    advanceEventTime(75); down(point)
                }
                compose.runOnIdle { isCurrent = false }
                compose.waitForIdle()
                assertTrue(zoom.panels.frames.isEmpty())
                if (restoreBeforeUp) {
                    compose.runOnIdle { isCurrent = true }
                    compose.waitForIdle()
                    compose.waitUntil(8_000) { zoom.panels.frames.size == 4 }
                }
                stage.performTouchInput { up() }
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(600)
                assertEquals(-1, zoom.panels.current)
                assertEquals(1f, zoom.scale, .001f)
                assertEquals(0, fallback)
                compose.runOnIdle { isCurrent = true }
                compose.waitForIdle()
            }
        } finally { loader.shutdown() }
    }

    @Test fun physicalSpineWidthAndFoldAreSharedByComposeAndStaticCurl() {
        val loader = ComicPageLoader(compose.activity)
        config = config.copy(mode = ComicMode.DOUBLE, doubleGapDp = 0f)
        val spread = ComicSpread(0, listOf(page, other))
        val layout = ComicLayout(listOf(spread), mapOf(0 to 0, 1 to 0))
        val hinge = Rect(180f, 0f, 208f, 360f)
        var fold by mutableStateOf(FoldPosture(FoldPose.None))
        var curl by mutableStateOf(false)
        try {
            loader.putProcessedForTest(slotCacheKey(page, config, book), bitmap(120, 240))
            loader.putProcessedForTest(slotCacheKey(other, config, book), bitmap(200, 250))
            compose.setContent {
                CompositionLocalProvider(LocalFoldPosture provides fold) {
                    Box(Modifier.requiredSize(520.dp, 360.dp).background(UiColor.Black).testTag("page")) {
                        if (!curl) DoubleSpreadContent(spread, config, loader, book, zoom, {}, rtl = false)
                        else ComicCurlStaticLayer(layout, config, loader, book, 0, 0, zoom, 1f,
                            gutter = hinge, onBitmapShown = {}, onRectsChanged = {})
                    }
                }
            }
            compose.waitForIdle()
            frame("spread") { image ->
                val y = 180
                val seam = 206
                assertTrue(Color.red(image.getPixel(seam, y)) < 200)
                assertEquals(Color.WHITE, image.getPixel(seam - 9, y))
                assertEquals(Color.WHITE, image.getPixel(seam + 9, y))
                assertEquals(Color.WHITE, image.getPixel(100, y))
                assertEquals(Color.WHITE, image.getPixel(350, y))
            }
            compose.runOnIdle { fold = FoldPosture(FoldPose.Book, Rect(180f, 0f, 208f, 2000f)) }
            compose.waitForIdle()
            for (renderCurl in listOf(false, true)) {
                compose.runOnIdle { curl = renderCurl }
                compose.waitForIdle()
                frame(if (renderCurl) "fold-curl" else "fold") { image ->
                    assertEquals(Color.WHITE, image.getPixel(178, 180))
                    for (x in 180 until 208) assertEquals(Color.BLACK, image.getPixel(x, 180))
                    assertEquals(Color.WHITE, image.getPixel(209, 180))
                }
            }
        } finally { loader.shutdown() }
    }


    @Test fun aSolitaryCoverOrOddLastPageUsesItsReadingPaneOnlyForAnActualHinge() {
        val loader = ComicPageLoader(compose.activity)
        config = config.copy(mode = ComicMode.DOUBLE, doubleGapDp = 0f, doubleFirstAlone = true)
        val before = FoldPosture(FoldPose.Book, Rect(180f, 0f, 208f, 2000f))
        var fold by mutableStateOf(before)
        var current by mutableStateOf(page)
        try {
            loader.putProcessedForTest(slotCacheKey(page, config, book), bitmap(120, 240))
            loader.putProcessedForTest(slotCacheKey(other, config, book), bitmap(120, 240))
            compose.setContent {
                CompositionLocalProvider(LocalFoldPosture provides fold) {
                    Box(Modifier.requiredSize(520.dp, 360.dp).background(UiColor.Black)
                        .testTag("page").comicZoomable(zoom, config, gestures)) {
                        SinglePageContent(current, config, loader, book, zoom, {})
                    }
                }
            }
            compose.waitForIdle()
            frame("cover-ltr") { image ->
                // 第 1 页（奇数）在 LTR 双页模式下是右页（recto）：落在右侧阅读窗格
                assertEquals(Color.BLACK, image.getPixel(90, 180))
                assertEquals(Color.BLACK, image.getPixel(200, 180))
                assertEquals(Color.WHITE, image.getPixel(280, 180))
            }
            compose.runOnIdle {
                current = other
                config = config.copy(direction = ComicDirection.RTL)
            }
            compose.waitForIdle()
            frame("tail-rtl") { image ->
                // 第 2 页（偶数）在 RTL 双页模式下是右页
                assertEquals(Color.BLACK, image.getPixel(90, 180))
                assertEquals(Color.BLACK, image.getPixel(200, 180))
                assertEquals(Color.WHITE, image.getPixel(280, 180))
            }
            compose.runOnIdle { fold = FoldPosture(FoldPose.Expanded) }
            compose.waitForIdle()
            frame("flat-tail") { image ->
                // 无铰链时仍按奇偶落在右半屏，而不是居中
                assertEquals(Color.BLACK, image.getPixel(90, 180))
                assertEquals(Color.BLACK, image.getPixel(200, 180))
                assertEquals(Color.WHITE, image.getPixel(280, 180))
            }
            val center = zoom.contentCenter
            assertNotNull("双页单页落位需要给出右半屏中心", center)
            assertTrue("落位中心应在右半屏: $center", center!!.x > 260f)
        } finally { loader.shutdown() }
    }


    @Test fun rtlPreviewReadoutsCommitOnceCancelCleanlyAndDeduplicateASplitScan() {
        val ctx = compose.activity
        val loader = ComicPageLoader(ctx)
        val store = ComicSettingsStore(ctx)
        val shown = List(6) { i -> ComicPageRef.Local("film-pair-$i", "/unused/$i") }
        val cfg = config.copy(mode = ComicMode.DOUBLE, direction = ComicDirection.RTL, splitWide = true)
        val original = ComicPageLayout.build(shown, emptyMap(), cfg)
        val split = ComicPageLayout.build(shown, mapOf(shown.first().id to SizeI(2100, 960)), cfg)
        for (slot in (original.spreads + split.spreads).flatMap { it.slots }.distinct()) {
            loader.putProcessedForTest(slotCacheKey(slot, cfg, book),
                bitmap(96, 155, if (slot.rawIndex % 2 == 0) Color.RED else Color.BLUE))
        }
        var layout by mutableStateOf(original)
        var current by mutableStateOf(0)
        val commits = mutableListOf<Int>()
        try {
            compose.setContent {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize().background(UiColor.Black)) {
                            ComicReaderChrome(
                                visible = true, panel = ComicPanel.NONE, onPanelChange = {}, title = "胶片",
                                chapterTitle = "甲", currentPage = layout.spreads[current].firstRawIndex + 1,
                                totalPages = shown.size, spreadCount = layout.spreadCount, currentSpread = current,
                                config = cfg, store = store, perBookConfig = false,
                                onPerBookConfigChange = {}, onConfigChange = {},
                                onJumpToSpread = { current = it; commits += it },
                                spreadFirstRaw = { layout.spreads[it].firstRawIndex }, onJumpToRawPage = {},
                                onGoPrev = {}, onGoNext = {}, autoRead = false, onAutoReadToggle = {},
                                toc = emptyList(), currentChapterIndex = 0, onJumpToChapter = null,
                                onPrevChapter = null, onNextChapter = null, chapterNavLabel = "章",
                                pages = shown, loader = loader, bookState = book, onBookStateChange = {},
                                onToggleControls = {}, onExit = {}, previewLayout = layout, previewBookKey = "pair-print",
                            )
                        }
                    }
                }
            }
            val slider = compose.onNodeWithContentDescription("阅读进度").assertIsDisplayed()
            fun check(label: String, percent: Int, index: Int) {
                compose.onNodeWithText("$label / 6").assertIsDisplayed()
                compose.onNodeWithText("· $percent%").assertIsDisplayed()
                val state = slider.fetchSemanticsNode().config
                assertEquals("第 $label 页，共 6 页，$percent%", state[SemanticsProperties.StateDescription])
                assertEquals(index.toFloat(), state[SemanticsProperties.ProgressBarRangeInfo].current, .001f)
            }
            fun middle() {
                slider.performTouchInput { down(Offset(width - 26.dp.toPx(), center.y)); moveTo(center, 65) }
                compose.mainClock.advanceTimeBy(100)
                check("3–4", 66, 1)
                assertTrue(commits.isEmpty())
            }
            check("1–2", 33, 0)
            middle()
            slider.performTouchInput { cancel() }
            check("1–2", 33, 0)
            middle()
            slider.performTouchInput { up() }
            check("3–4", 66, 1)
            assertEquals(listOf(1), commits)
            slider.performTouchInput { down(center); moveTo(Offset(1f, center.y), 60) }
            compose.mainClock.advanceTimeBy(100)
            check("5–6", 100, 2)
            frame("paired-preview") { assertTrue(it.width > 0) }
            slider.performTouchInput { cancel() }
            check("3–4", 66, 1)
            assertEquals(listOf(1), commits)
            compose.runOnIdle { current = 0; layout = split }
            compose.waitForIdle()
            check("1", 16, 0)
            assertEquals(listOf(1), commits)
        } finally { loader.shutdown() }
    }


    private fun withRealBook(
        key: String, cfg: ComicReaderConfig, count: Int, wide: Int = -1, start: Int = 0,
        verify: (List<Pair<Int, Boolean>>, List<Pair<Int, Boolean>>, () -> Unit) -> Unit,
    ) {
        val ctx = compose.activity
        val store = ComicSettingsStore(ctx)
        store.saveBookConfig(key, cfg)
        val files = List(count) { i ->
            File(ctx.cacheDir, "$key-$i.png").also { file ->
                val bitmap = bitmap(if (wide == i) 410 else 120, 180, if (i % 2 == 0) Color.BLUE else Color.RED)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
        val refs = files.mapIndexed { i, f -> ComicPageRef.Local("$key-$i", f.absolutePath) }
        val local = mutableListOf<Pair<Int, Boolean>>()
        val online = mutableListOf<Pair<Int, Boolean>>()
        var mounted by mutableStateOf(true)
        var entry by mutableStateOf(start)
        try {
            compose.setContent {
                MaterialTheme {
                    if (mounted) ComicReaderCore(refs, key, "甲", key, entry,
                        onPageChanged = { raw, finished -> local += raw to finished },
                        onPagePosition = { raw, unread -> online += raw to unread }, onExit = {})
                }
            }
            fun ready() {
                compose.waitUntil(12_000) {
                    local.isNotEmpty() && compose.onAllNodesWithContentDescription("阅读进度").fetchSemanticsNodes().isNotEmpty()
                }
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(750)
                compose.waitForIdle()
            }
            ready()
            verify(local, online) {
                compose.runOnIdle { mounted = false }
                compose.waitForIdle()
                compose.runOnIdle { entry = 0; mounted = true }
                compose.waitForIdle()
                ready()
            }
        } finally { files.forEach { it.delete() } }
    }

    @Test fun aColdAndReopenedBookDoesNotPublishAnEarlierLeafWhenPrecedingSizesResolve() {
        val cfg = config.copy(mode = ComicMode.DOUBLE, direction = ComicDirection.RTL, splitWide = true,
            pageAnim = ComicPageAnim.NONE)
        withRealBook("cold-wide", cfg, count = 7, wide = 1, start = 3) { local, online, reopen ->
            fun check() {
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("4–5 / 7").fetchSemanticsNodes().isNotEmpty()
                }
                assertTrue(local.isNotEmpty() && local.all { it.first == 3 && !it.second })
                assertTrue(online.isNotEmpty() && online.all { it.first == 3 })
                val store = ComicSettingsStore(compose.activity)
                assertEquals(3, store.loadChapterResume("cold-wide", "cold-wide-0")!!.page)
            }
            check()
            val before = local.size
            reopen()
            check()
            assertTrue(local.size > before)
            compose.onNodeWithContentDescription("错页微调 −1").assertIsEnabled().performClick()
            compose.waitUntil(8_000) { local.last().first == 2 }
            assertEquals(2, online.last().first)
        }
    }

    @Test fun lastPairKeepsTheLocalFirstRawAndCompletesOnlineOnTheActualLastLeaf() {
        val cfg = config.copy(mode = ComicMode.DOUBLE, pageAnim = ComicPageAnim.NONE)
        withRealBook("last-pair", cfg, count = 5) { local, online, _ ->
            compose.onNodeWithContentDescription("错页微调 +1").assertIsEnabled().performClick()
            compose.waitUntil(8_000) { local.last() == (1 to false) }
            compose.runOnIdle {
                assertTrue(ComicVolumeKeyBridge.dispatch(android.view.KeyEvent.KEYCODE_VOLUME_DOWN, true))
            }
            compose.waitForIdle()
            compose.waitUntil(8_000) { local.last() == (3 to true) }
            assertEquals(4 to false, online.last())
            compose.onNodeWithText("4–5 / 5").assertIsDisplayed()
            compose.onNodeWithText("· 100%").assertIsDisplayed()
            val store = ComicSettingsStore(compose.activity)
            assertEquals(3, store.loadChapterResume("last-pair", "last-pair-0")!!.page)
        }
    }

    @Test fun singleSplitPageIsNotFinishedBeforeItsSecondHalfInRtl() {
        val cfg = config.copy(mode = ComicMode.SINGLE, direction = ComicDirection.RTL, splitWide = true,
            pageAnim = ComicPageAnim.NONE)
        withRealBook("one-scan", cfg, count = 1, wide = 0) { local, online, _ ->
            val slider = compose.onNodeWithContentDescription("阅读进度")
            compose.waitUntil(8_000) {
                slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription].contains("右")
            }
            assertTrue(local.isNotEmpty() && local.none { it.second })
            assertEquals(0 to true, online.last())
            compose.runOnIdle {
                assertTrue(ComicVolumeKeyBridge.dispatch(android.view.KeyEvent.KEYCODE_VOLUME_UP, true))
            }
            compose.waitForIdle()
            compose.waitUntil(8_000) { local.last() == (0 to true) }
            assertEquals(0 to false, online.last())
            assertTrue(slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription].contains("左"))
        }
    }

    @Test fun readerControlsAdjustAnActualLocalBookWithoutMutatingInputOrGlobalConfig() {
        val ctx = compose.activity
        val store = ComicSettingsStore(ctx)
        val key = "pair-actual"
        val cfg = config.copy(mode = ComicMode.DOUBLE, pageAnim = ComicPageAnim.NONE, doubleGapDp = 0f)
        store.saveBookConfig(key, cfg)
        val files = List(6) { i ->
            File(ctx.cacheDir, "pair-$i.png").also { file ->
                val bitmap = bitmap(120 + 10 * i, 180, if (i % 2 == 0) Color.BLUE else Color.RED)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
        val refs = files.mapIndexed { i, f -> ComicPageRef.Local("leaf-$i", f.absolutePath) }
        val positions = mutableListOf<Int>()
        val nextRefs = refs.mapIndexed { i, ref -> ref.copy(id = "next-$i") }
        var second by mutableStateOf(false)
        val visibleChapters = mutableListOf<Boolean>()
        try {
            compose.setContent {
                MaterialTheme {
                    val next = second
                    ComicReaderCore(if (next) nextRefs else refs, "合成封面", if (next) "乙" else "甲", key, 0,
                        currentChapterIndex = if (next) 1 else 0, onPageChanged = { raw, _ ->
                            positions += raw
                            visibleChapters += next
                        }, onExit = {})
                }
            }
            compose.waitUntil(10_000) { positions.lastOrNull() == 0 &&
                compose.onAllNodesWithContentDescription("错页微调 +1").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("错页微调 −1").assertIsNotEnabled()
            for (target in listOf(1, 2, 1, 0)) {
                val action = if (target > positions.last()) "+1" else "−1"
                compose.onNodeWithContentDescription("错页微调 $action").assertIsDisplayed().assertIsEnabled().performClick()
                compose.waitUntil(8_000) { positions.lastOrNull() == target }
                compose.waitUntil(8_000) {
                    (target + 1..target + 2).all {
                        compose.onAllNodesWithContentDescription("第 $it 页").fetchSemanticsNodes().any { node ->
                            node.boundsInRoot.width > 1f && node.boundsInRoot.height > 1f
                        }
                    }
                }
                if (target == 1) frame("reader-offset") { assertTrue(it.height > 0) }
                assertEquals(refs.indices.toList(), refs.map { it.id.removePrefix("leaf-").toInt() })
            }
            compose.onNodeWithContentDescription("错页微调 −1").assertIsNotEnabled()
            compose.onNodeWithContentDescription("错页微调 +1").performClick()
            compose.waitUntil(8_000) { positions.lastOrNull() == 1 }
            compose.runOnIdle { second = true }
            compose.waitForIdle()
            compose.waitUntil(8_000) { visibleChapters.lastOrNull() == true && positions.lastOrNull() == 0 }
            compose.onNodeWithContentDescription("错页微调 −1").assertIsNotEnabled()
            compose.waitUntil(8_000) {
                compose.onAllNodesWithContentDescription("第 2 页").fetchSemanticsNodes().any { it.boundsInRoot.width > 1f }
            }
            compose.runOnIdle { second = false }
            compose.waitForIdle()
            compose.waitUntil(8_000) { visibleChapters.lastOrNull() == false && positions.lastOrNull() == 1 }
            compose.onNodeWithContentDescription("错页微调 −1").assertIsEnabled()
            assertEquals(cfg, store.effectiveConfig(key).config)
            assertTrue(store.loadBookState(key).mergeAnchors.isEmpty())
        } finally { files.forEach { it.delete() } }
    }
}
