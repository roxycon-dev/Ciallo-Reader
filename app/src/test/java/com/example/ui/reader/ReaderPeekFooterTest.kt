package com.example.ui.reader

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.BatteryManager
import androidx.activity.ComponentActivity
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.ReaderScreen
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.pageturn.PageTurnType
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderPeekFooterTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun battery(level: Int, scale: Int) = Intent(Intent.ACTION_BATTERY_CHANGED)
        .putExtra(BatteryManager.EXTRA_LEVEL, level).putExtra(BatteryManager.EXTRA_SCALE, scale)

    private fun capture(name: String) = compose.runOnIdle {
        val view = compose.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(image))
            val folder = File("build/reports/crystal-peek").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { image.recycle() }
    }

    @Test fun batteryAndChapterEstimatesAreBoundedAndDoNotInventMissingLevels() {
        assertNull(batteryPercent(null))
        assertNull(batteryPercent(battery(-1, 100)))
        assertNull(batteryPercent(battery(3, 0)))
        assertNull(batteryPercent(battery(101, 100)))
        assertEquals(75, batteryPercent(battery(3, 4)))
        assertEquals(0, remainingChapterMinutes(200, 1f))
        assertEquals(1, remainingChapterMinutes(1, 0f))
        assertEquals(2, remainingChapterMinutes(1800, .5f))
        assertEquals(4, remainingChapterMinutes(1800, Float.NaN))
    }

    @Test fun onlyAReleasedTapShowsAHiddenByDefaultNonRepaginatingFooter() {
        val phase = mutableFloatStateOf(0f)
        var enabled by mutableStateOf(true)
        var local by mutableFloatStateOf(.5f)
        compose.setContent {
            CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH, LocalReduceMotion provides false) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.BottomCenter) {
                        ReaderPeekFooter("页脚", Color.Black, enabled, phase, 1, 3, 1800, { local },
                            Modifier.fillMaxWidth().padding(horizontal = 18.dp))
                    }
                }
            }
        }
        val footer = compose.onNodeWithText("页脚").assertIsDisplayed()
        val info = compose.onNodeWithText("本章约剩", substring = true)
        val before = footer.fetchSemanticsNode().boundsInRoot
        footer.performTouchInput { down(center); moveBy(Offset(36.dp.toPx(), 0f)); up() }
        footer.performTouchInput { down(center); cancel() }
        footer.performTouchInput { down(center); down(1, centerRight); up(1); up(0) }
        footer.performTouchInput { longClick(center, 700) }
        info.assertDoesNotExist()
        footer.performTouchInput { click(Offset(6.dp.toPx(), center.y)) }
        compose.mainClock.advanceTimeBy(250)
        info.assertIsDisplayed()
        compose.runOnIdle { compose.activity.sendBroadcast(battery(3, 4).setPackage(compose.activity.packageName)) }
        compose.mainClock.advanceTimeBy(60)
        compose.onNodeWithText("电量 75%", substring = true).assertIsDisplayed()
        compose.onNodeWithText("全书 50%", substring = true).assertIsDisplayed()
        compose.onNodeWithText("本章约剩 2 分钟", substring = true).assertIsDisplayed()
        assertEquals(before, footer.fetchSemanticsNode().boundsInRoot)
        capture("footer")
        compose.runOnIdle { local = .75f }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("本章约剩 1 分钟", substring = true).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_000)
        info.assertIsDisplayed()
        footer.performTouchInput { click(Offset(width - 6.dp.toPx(), center.y)) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        info.assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_600)
        info.assertDoesNotExist()
        compose.runOnIdle { phase.floatValue = 1f }
        footer.performTouchInput { click() }
        info.assertDoesNotExist()
        compose.runOnIdle { phase.floatValue = 0f }
        compose.onNodeWithText("页脚").performClick()
        info.assertIsDisplayed()
        compose.runOnIdle { enabled = false }
        info.assertDoesNotExist()
        compose.runOnIdle { enabled = true }
        info.assertDoesNotExist()
    }

    @Test fun mirroredLProfilesKeepTheWholeViewportEditableAndCancelDoesNotPersist() {
        val right = oneHandZones(true)
        val left = oneHandZones(false)
        fun action(zones: List<TouchZone>, x: Float, y: Float) = TouchZone.hit(zones, x, y)?.tap
        assertEquals(TouchAction.NEXT, action(right, .90f, .5f))
        assertEquals(TouchAction.NEXT, action(left, .10f, .5f))
        assertEquals(TouchAction.NEXT, action(left, .90f, .85f))
        assertEquals(TouchAction.PREVIOUS, action(right, .85f, .15f))
        assertEquals(TouchAction.CONTROLS, action(left, .5f, .5f))
        for (x in 0..24) for (y in 0..24) {
            val a = action(right, x / 24f, y / 24f)
            assertNotNull(a)
            assertEquals(a, action(left, 1f - x / 24f, y / 24f))
        }
        assertEquals(right, TouchZone.decode(TouchZone.encode(right)))
        assertTrue(left.all { it.distanceDp == null && it.swipe == SwipeAction.PAGE })
        var saved: List<TouchZone>? = null
        var sessions by mutableIntStateOf(0)
        val original = listOf(TouchZone(id = "my-existing-zone", distanceDp = 84f))
        compose.setContent {
            MaterialTheme {
                key(sessions) {
                    TouchZoneEditor(original, emptyList(), 50f,
                        onSave = { saved = it }, onDismiss = { sessions++ })
                }
            }
        }
        compose.onNodeWithText("左手 L").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("取消编辑").performClick()
        compose.runOnIdle { assertNull(saved); assertEquals(1, sessions) }
        compose.onNodeWithText("右手 L").assertIsDisplayed().performClick()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertEquals(right, saved); assertEquals(2, sessions) }
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun realReaderFooterDoesNotTurnThePageOrMoveItsOpening() {
        val book = Book(id = 21, title = "泊岸", filePath = "sample", totalChapters = 2)
        val chapters = List(2) { n -> Chapter(bookId = 21, chapterOrder = n, title = "渡口",
            content = "天还未亮，渡船已经离岸。\n" + "潮水敲打着石阶。\n".repeat(260)) }
        compose.setContent {
            val context = LocalContext.current
            val prefs = remember { PreferencesManager(context).apply {
                readerTheme = 1; pageTurnMode = PageTurnType.COVER.id; showOverlayHeaderFooter = true
            } }
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.LOW) {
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
        compose.waitUntil(15_000) { compose.onAllNodesWithText("CHAPTER 01").fetchSemanticsNodes().isNotEmpty() }
        val opening = compose.onAllNodesWithText("天还未亮", substring = true).onFirst().assertIsDisplayed()
        val before = opening.fetchSemanticsNode().boundsInRoot
        val footer = compose.onNode(hasClickAction() and hasText("%", substring = true)).assertIsDisplayed()
        footer.performTouchInput { click(Offset(width - 10.dp.toPx(), center.y)) }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("本章约剩", substring = true).assertIsDisplayed()
        assertEquals(before, opening.fetchSemanticsNode().boundsInRoot)
        capture("actual-reader")
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("本章约剩", substring = true).assertDoesNotExist()
        assertEquals(before, opening.fetchSemanticsNode().boundsInRoot)
    }
}
