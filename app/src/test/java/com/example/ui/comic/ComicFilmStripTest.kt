package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.design.ReadingPalette
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.PaperCrystal
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComicFilmStripTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()
    private val pages = List(6) { ComicPageRef.Local("book-1-page-$it", "/missing/$it") }
    private val book = ComicBookState()
    private val dual = ComicReaderConfig(mode = ComicMode.DOUBLE, direction = ComicDirection.LTR, doubleFirstAlone = true)

    @Test fun firstLastMissingAndDoubleSpreadsUsePhysicalNeighborsOnly() {
        val layout = ComicPageLayout.build(pages, emptyMap(), dual)
        fun film(index: Int, reverse: Boolean = false) =
            comicFilmWindow(index, layout.spreadCount, reverse) { layout.spreads[it] }
        assertNull(film(-1))
        assertNull(film(layout.spreadCount))
        assertNull(comicFilmWindow(1, 2, false) { null })
        assertNull(comicFilmWindow(0, 1, false) { ComicSpread(0, emptyList()) })
        assertNull(film(0)!!.left)
        assertNull(film(layout.spreadCount - 1)!!.right)
        assertNull(film(0, true)!!.right)
        assertNull(film(layout.spreadCount - 1, true)!!.left)
        val forward = film(1)!!
        assertEquals(listOf(0, 1, 2, 3),
            (listOf(forward.left) + forward.center + forward.right).map { it?.rawIndex })
        val reverse = film(1, true)!!
        assertEquals(listOf(3, 2, 1, 0),
            (listOf(reverse.left) + reverse.center + reverse.right).map { it?.rawIndex })
        assertEquals("第 2–3 页", reverse.spread.filmLabel())
        assertTrue(dual.copy(direction = ComicDirection.RTL).reversesScrubber())
        for (mode in listOf(ComicMode.CONTINUOUS, ComicMode.WEBTOON)) {
            assertFalse(dual.copy(mode = mode, direction = ComicDirection.RTL).reversesScrubber())
        }
    }

    @Test fun processedHalvesAreNeverRecroppedAndRawSlicesRespectRotation() {
        val layout = ComicPageLayout.build(pages, mapOf(pages[0].id to SizeI(2000, 1000)),
            ComicReaderConfig(splitWide = true, direction = ComicDirection.RTL))
        val frame = comicFilmWindow(0, layout.spreadCount, true, layout.spreads::get)!!
        val slot = frame.center.single()
        assertEquals(ComicSplitHalf.RIGHT, slot.half)
        assertEquals(ComicSplitHalf.LEFT, frame.left?.half)
        assertEquals("第 1 页 · 右", frame.spread.filmLabel())
        assertEquals(IntRect(110, 0, 200, 100), comicFilmRegion(slot, 200, 100, true, 0, .55f))
        assertEquals(IntRect(0, 0, 90, 100), comicFilmRegion(slot, 90, 100, false, 0, .55f))
        val slice = ComicSlot(pages.first(), 0, slice = ComicPageSlice(0, 4, 0f, .25f))
        assertEquals(IntRect(0, 0, 40, 80), comicFilmRegion(slice, 160, 80, true, 90, .5f))
        assertEquals(IntRect(0, 60, 160, 80), comicFilmRegion(slice, 160, 80, true, 180, .5f))
        assertEquals(IntRect(120, 0, 160, 80), comicFilmRegion(slice, 160, 80, true, 270, .5f))
        assertEquals(IntRect(0, 0, 160, 20), comicFilmRegion(slice, 160, 80, false, 270, .5f))
    }

    @Test fun lowQualityAndRemoteNeighborsNeverStartExtraThumbnailRequests() {
        val primary = ComicSlot(pages[0], 0)
        val local = ComicSlot(pages[1], 1)
        val remote = ComicSlot(ComicPageRef.Remote("fixture", "https://invalid.invalid/fixture"), 2)
        assertTrue(canLoadFilmThumbnail(primary, primary, false, 0))
        assertTrue(canLoadFilmThumbnail(local, primary, true, -1))
        assertFalse(canLoadFilmThumbnail(local, primary, false, -1))
        assertFalse(canLoadFilmThumbnail(local, primary, true, 0))
        assertFalse(canLoadFilmThumbnail(remote, primary, true, 2))
        assertFalse(canLoadFilmThumbnail(primary.copy(half = ComicSplitHalf.LEFT), primary, true, 2))
    }

    private fun page(color: Color): Bitmap =
        Bitmap.createBitmap(84, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(color.toArgb()) }

    @Test fun ambientRimUsesTheVisiblePageAndDropsTheOldBookOnAnyMiss() {
        val sources = List(2) { ComicPageLoader(compose.activity, minimal = true) }
        val slot = ComicSlot(pages.first(), 0)
        val cacheKey = slotCacheKey(slot, dual, book)
        var source by mutableIntStateOf(0)
        var quality by mutableStateOf(RenderQuality.HIGH)
        var visible by mutableStateOf(true)
        var rendered = Color.Unspecified
        try {
            sources[0].putProcessedForTest(cacheKey, page(Color.Red))
            compose.setContent {
                CompositionLocalProvider(LocalRenderQuality provides quality) {
                    val rim = rememberCinemaRim(visible, sources[source], slot, dual, book,
                        "book-$source", "第一章", 0)
                    SideEffect { rendered = rim }
                }
            }
            assertEquals(0xD4141312.toInt(), ReadingPalette.ChromeSurface.toArgb())
            val red = lerp(PaperCrystal.WarmWhite, Color.Red, .18f).copy(alpha = .32f)
            compose.waitUntil(5000) { rendered == red }
            compose.runOnIdle { source = 1 }
            compose.runOnIdle { assertEquals(cinemaRim(), rendered) }
            sources[1].putReadingPreviewForTest(cacheKey, page(Color.Blue))
            compose.waitUntil(5000) { rendered == cinemaRim(Color.Blue) }
            compose.runOnIdle { quality = RenderQuality.MINIMAL }
            compose.runOnIdle { assertEquals(cinemaRim(), rendered); quality = RenderQuality.HIGH; visible = false }
            compose.runOnIdle { assertEquals(cinemaRim(), rendered) }
        } finally {
            sources.forEach { it.shutdown(); it.clearProcessedCache() }
        }
    }

    private fun frame(name: String): Bitmap = compose.runOnIdle {
        val view = compose.activity.window.decorView
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
            view.draw(Canvas(it))
            val folder = File("build/reports/crystal-editorial").apply { mkdirs() }
            File(folder, "film-$name.png").outputStream().use { out -> it.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
    }

    @Test fun actualScrubberShowsNeighborEdgesAndCommitsOnlyOnRelease() {
        val loader = ComicPageLoader(compose.activity, minimal = true)
        val settings = ComicSettingsStore(compose.activity)
        val config = dual.copy(mode = ComicMode.SINGLE)
        val displayed = pages.take(5)
        val layout = ComicPageLayout.build(displayed, emptyMap(), config)
        val commits = mutableListOf<Int>()
        var current by mutableIntStateOf(0)
        val colors = listOf(Color.Cyan, Color.Red, Color.Green, Color.Blue, Color.Yellow)
        for (spread in layout.spreads) {
            loader.putProcessedForTest(slotCacheKey(spread.slots.first(), config, book), page(colors[spread.index]))
        }
        try {
            compose.setContent {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH,
                    LocalReduceMotion provides true, LocalHapticsEnabled provides false) {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize().background(Color(0xffeeeeee))) {
                            ComicReaderChrome(
                                visible = true, panel = ComicPanel.NONE, onPanelChange = {}, title = "合成漫画",
                                chapterTitle = "第一章", currentPage = current + 1, totalPages = displayed.size,
                                spreadCount = layout.spreadCount, currentSpread = current, config = config, store = settings,
                                perBookConfig = false, onPerBookConfigChange = {}, onConfigChange = {},
                                onJumpToSpread = { current = it; commits.add(it) }, spreadFirstRaw = { it }, onJumpToRawPage = {},
                                onGoPrev = {}, onGoNext = {}, autoRead = false, onAutoReadToggle = {},
                                toc = emptyList(), currentChapterIndex = 0, onJumpToChapter = null,
                                onPrevChapter = null, onNextChapter = null, chapterNavLabel = "章",
                                pages = displayed, loader = loader, bookState = book, onBookStateChange = {},
                                onToggleControls = {}, onExit = {}, previewLayout = layout, previewBookKey = "fixture",
                            )
                        }
                    }
                }
            }
            val slider = compose.onNodeWithContentDescription("阅读进度").assertIsDisplayed()
            fun readout(page: Int, percent: Int) {
                compose.onNodeWithText("$page / 5").assertIsDisplayed()
                compose.onNodeWithText("· $percent%").assertIsDisplayed()
                val state = slider.fetchSemanticsNode().config
                assertEquals("第 $page 页，共 5 页，$percent%", state[SemanticsProperties.StateDescription])
                assertEquals(page - 1f, state[SemanticsProperties.ProgressBarRangeInfo].current, .001f)
            }
            fun previewMiddle() {
                slider.performTouchInput { down(Offset(26.dp.toPx(), center.y)); moveTo(center, 60L) }
                compose.mainClock.advanceTimeBy(100)
                readout(3, 60)
                assertTrue(commits.isEmpty())
            }
            readout(1, 20)
            previewMiddle()
            slider.performTouchInput { cancel() }
            readout(1, 20)
            assertTrue(commits.isEmpty())
            previewMiddle()
            slider.performTouchInput {
                down(1, center + Offset(20.dp.toPx(), 0f))
                up(1)
                up(0)
            }
            readout(1, 20)
            previewMiddle()
            assertTrue(commits.isEmpty())
            val sheet = frame("scrubbing")
            try {
                val y = (0 until sheet.height).first { row ->
                    sheet.getPixel(sheet.width / 2, row) == Color.Green.toArgb()
                } + 32
                val strip = (0 until sheet.width).map { Color(sheet.getPixel(it, y)) }
                assertTrue("No previous print", strip.take(sheet.width / 2).count { it.red > .5f && it.blue < .1f } > 8)
                assertTrue("No next print", strip.drop(sheet.width / 2).count { it.blue > .5f && it.red < .1f } > 8)
            } finally { sheet.recycle() }
            slider.performTouchInput { up() }
            compose.runOnIdle { assertEquals(listOf(2), commits) }
            readout(3, 60)
            val closed = frame("released")
            try {
                assertTrue((0 until closed.height).none { row ->
                    closed.getPixel(closed.width / 2, row) == Color.Green.toArgb()
                })
            } finally { closed.recycle() }
            slider.performTouchInput { down(center); moveTo(Offset(width - 1f, center.y)) }
            readout(5, 100)
            slider.performTouchInput { cancel() }
            readout(3, 60)
            compose.runOnIdle { assertEquals(listOf(2), commits) }
        } finally {
            loader.shutdown()
            loader.clearProcessedCache()
        }
    }
}
