package com.example.ui.comic

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.reader.LocalSelectionLoupeFactory
import com.example.ui.reader.SelectionLoupe
import com.example.ui.wenku.LocalViewportSheetHandle
import com.example.ui.wenku.LocalViewportSheetSurface
import com.example.ui.wenku.WenkuSheetHost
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
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
class ComicInteractionW5Test {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private fun page(): ComicPageRef.Local {
        val file = File(compose.activity.cacheDir, "w5-synthetic.png")
        val b = Bitmap.createBitmap(180, 280, Bitmap.Config.ARGB_8888)
        b.eraseColor(android.graphics.Color.rgb(242, 226, 174))
        file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b.recycle()
        return ComicPageRef.Local("synthetic-leaf", file.absolutePath)
    }

    private fun awaitDescription(label: String) {
        compose.waitUntil(12_000) {
            compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    @Test fun sideTapsCommitOnUpEvenBackToBackButCentreDoubleTapStillZooms() {
        val zoom = ComicZoomState().apply {
            contentSize = Size(320f, 480f)
            containerSize = Size(320f, 600f)
        }
        val taps = mutableListOf<Offset>()
        val callbacks = ComicGestureCallbacks({ point, _ -> taps.add(point) }, {}, {}, {})
        compose.setContent {
            Box(Modifier.size(320.dp, 600.dp).testTag("zoom")
                .comicZoomable(zoom, ComicReaderConfig(direction = ComicDirection.LTR,
                    gestureEdgeSwipe = false, doubleTapZoom = true), callbacks)) {
                ZoomableImageLayer(zoom, ComicFit.FIT_PAGE) { Box(Modifier.fillMaxSize()) }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val target = compose.onNodeWithTag("zoom")
        repeat(2) { index ->
            target.performTouchInput {
                advanceEventTime(70)
                down(Offset(width * .8f, height * .5f)); advanceEventTime(40); up()
            }
            compose.runOnIdle { assertEquals(index + 1, taps.size) }
        }
        target.performTouchInput {
            repeat(2) { advanceEventTime(70); down(center); advanceEventTime(40); up() }
        }
        compose.mainClock.advanceTimeBy(650)
        compose.runOnIdle {
            assertEquals(2, taps.size)
            assertTrue(zoom.scale > 1f)
        }
    }

    @Test fun visualCornerOnARotatedPageSavesInSourceSpaceAndReleasesTheLens() {
        val ref = page()
        val loader = ComicPageLoader(compose.activity)
        val points = mutableListOf<Offset>()
        var dismissals = 0
        val lens = object : SelectionLoupe {
            override fun show(point: Offset) { points.add(point) }
            override fun dismiss() { dismissals++ }
        }
        var saved: FloatArray? = null
        try {
            compose.setContent {
                CompositionLocalProvider(LocalSelectionLoupeFactory provides { lens }) {
                    MaterialTheme {
                        ComicCropSheet(ref, loader, ComicReaderConfig(bookRotation = 180,
                            manualCrop = listOf(.2f, .2f, .8f, .9f)), {},
                            { l, t, r, b -> saved = floatArrayOf(l, t, r, b) },
                            bookState = ComicBookState(pageRotations = mapOf(ref.id to 270)))
                    }
                }
            }
            awaitDescription("裁剪选区")
            val selection = compose.onNodeWithContentDescription("裁剪选区")
            val rect = selection.fetchSemanticsNode().boundsInRoot
            assertEquals(280f / 180f, rect.width / rect.height, .025f)
            selection.performTouchInput {
                swipe(Offset(width * .1f, height * .2f), Offset(width * .25f, height * .35f), 300)
            }
            compose.runOnIdle {
                assertEquals(1, dismissals)
                assertTrue(points.isNotEmpty())
                assertEquals(rect.left + rect.width * .25f, points.last().x, 2f)
                assertEquals(rect.top + rect.height * .35f, points.last().y, 2f)
            }
            selection.performTouchInput {
                down(Offset(width * .25f, height * .35f))
                moveBy(Offset(1f, 1f))
                cancel()
            }
            compose.onNodeWithText("保存").performClick()
            compose.runOnIdle {
                assertEquals(2, dismissals)
                assertArrayEquals(floatArrayOf(.35f, .2f, .8f, .75f), saved!!, .012f)
            }
        } finally { loader.shutdown() }
    }

    @Test fun settingsPopsChildrenToTheSameTabAndTocJumpHidesBothOverlays() {
        val refs = listOf(page())
        val key = "w5-reader"
        ComicSettingsStore(compose.activity).saveBookConfig(key,
            ComicReaderConfig(pageAnim = ComicPageAnim.NONE, fit = ComicFit.FIT_PAGE))
        val jumps = mutableListOf<Int>()
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                MaterialTheme {
                    ComicReaderCore(refs, "合成漫画", "第一话", key, 0,
                        toc = listOf(ComicTocEntry("a", "第一话"), ComicTocEntry("b", "去海边")),
                        currentChapterIndex = 0, onJumpToChapter = { jumps.add(it) }, onExit = {})
                }
            }
        }
        awaitDescription("阅读进度")
        compose.onNodeWithContentDescription("阅读设置").performClick()
        compose.onNodeWithText("图像").performClick()
        val crop = compose.onNodeWithText("手动裁边")
        crop.performScrollTo()
        val top = crop.fetchSemanticsNode().boundsInRoot.top
        crop.performClick()
        awaitDescription("裁剪选区")
        compose.onNodeWithText("取消").performClick()
        crop.assertIsDisplayed()
        assertEquals(top, crop.fetchSemanticsNode().boundsInRoot.top, 2f)
        compose.onNodeWithText("预设管理").performClick()
        compose.onNodeWithContentDescription("关闭阅读预设").performClick()
        crop.assertIsDisplayed()
        assertEquals(top, crop.fetchSemanticsNode().boundsInRoot.top, 2f)
        val start = compose.onNodeWithText("阅读设置").fetchSemanticsNode().boundsInRoot.center
        compose.onRoot().performTouchInput { swipe(start, start + Offset(0f, height * .31f), 450) }
        compose.onNodeWithContentDescription("关闭阅读设置").assertDoesNotExist()
        compose.onNodeWithContentDescription("目录").performClick()
        compose.onNodeWithText("去海边").performClick()
        compose.onNodeWithContentDescription("关闭目录").assertDoesNotExist()
        compose.onNodeWithContentDescription("阅读进度").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(1), jumps) }
    }

    @Test fun fadeAndWebtoonShowARealAdjacentTitleAndOnlyNavigateOnRelease() {
        val refs = listOf(page())
        val modes = listOf(
            ComicReaderConfig(direction = ComicDirection.RTL, pageAnim = ComicPageAnim.FADE,
                fit = ComicFit.FIT_PAGE, gestureEdgeSwipe = false),
            ComicReaderConfig(mode = ComicMode.WEBTOON, gestureEdgeSwipe = false)
        )
        val store = ComicSettingsStore(compose.activity)
        modes.forEachIndexed { index, mode -> store.saveBookConfig("w5-edge-$index", mode) }
        var mode by mutableIntStateOf(0)
        var visits = 0
        compose.setContent {
            key(mode) {
                MaterialTheme {
                    ComicReaderCore(refs, "合成漫画", "第一话", "w5-edge-$mode", 0,
                        modifier = Modifier.testTag("reader"),
                        toc = listOf(ComicTocEntry("a", "第一话"), ComicTocEntry("b", "远方的灯塔")),
                        currentChapterIndex = 0, onNextChapter = { visits++ }, onExit = {})
                }
            }
        }
        for (i in modes.indices) {
            compose.runOnIdle { mode = i }
            awaitDescription("阅读进度")
            val reader = compose.onNodeWithTag("reader")
            repeat(2) { pass ->
                // Inspect exactly the in-progress drag rather than advancing the
                // clock until idle with a pointer still held (long-press timers).
                compose.mainClock.autoAdvance = false
                try {
                    reader.performTouchInput {
                        down(center)
                        repeat(6) { moveBy(if (i == 0) Offset(17f, 0f) else Offset(0f, -17f), 30) }
                    }
                    compose.mainClock.advanceTimeBy(32L)
                    compose.onNodeWithText("远方的灯塔", substring = true).assertIsDisplayed()
                    compose.runOnIdle { assertEquals(i, visits) }
                    reader.performTouchInput { if (pass == 0) cancel() else up() }
                } finally {
                    compose.mainClock.autoAdvance = true
                }
                compose.waitForIdle()
                compose.onNodeWithText("远方的灯塔", substring = true).assertDoesNotExist()
                compose.runOnIdle { assertEquals(i + pass, visits) }
            }
        }
    }

    @Test
    @Config(sdk = [24])
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    fun viewportUsesTheShortSurfaceNotWindowHeightAndReboundsOnCancelInRtl() {
        var visible by mutableStateOf(true)
        var dismissed = 0
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalReduceMotion provides true) {
                MaterialTheme {
                    WenkuSheetHost(visible, null, { visible = false; dismissed++ }, viewportContent = true,
                        scrimAlpha = 0f) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                            Column(Modifier.fillMaxWidth().height(260.dp).then(LocalViewportSheetSurface.current)) {
                                Box(Modifier.fillMaxWidth().height(56.dp)
                                    .then(LocalViewportSheetHandle.current).testTag("handle"))
                                Box(Modifier.weight(1f).fillMaxWidth().testTag("content"))
                            }
                        }
                    }
                }
            }
        }
        val handle = compose.onNodeWithTag("handle")
        val start = handle.fetchSemanticsNode().boundsInRoot.center
        val root = compose.onRoot()
        root.performTouchInput {
            down(start)
            repeat(4) { moveBy(Offset(0f, 11f), 30) }
        }
        assertTrue(handle.fetchSemanticsNode().boundsInRoot.center.y > start.y + 12f)
        root.performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(0, dismissed)
        assertEquals(start.y, handle.fetchSemanticsNode().boundsInRoot.center.y, 1f)
        root.performTouchInput { swipe(start, start + Offset(0f, 110f), durationMillis = 750) }
        compose.waitForIdle()
        handle.assertDoesNotExist()
        assertEquals(1, dismissed)
    }
}
