package com.example.ui

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import com.example.data.Book
import com.example.data.ReadingSession
import com.example.ui.comic.ComicZoomState
import com.example.ui.components.ReadingTrendCard
import com.example.ui.components.chartSlot
import com.example.ui.pageturn.releasePageSpec
import com.example.ui.reader.ReaderSelectionSheet
import com.example.ui.reader.ReaderTextSelection
import com.example.ui.wenku.ArchiveShelf
import com.example.ui.wenku.coverCloth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.components.CialloCrystalSlider
import com.example.ui.components.CrystalSliderVariant
import com.example.ui.components.dockSlotVelocity
import com.example.ui.theme.*
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.wenkuSymbolForIconName
import com.github.takahirom.roborazzi.*
import eu.wewox.pagecurl.ExperimentalPageCurlApi
import eu.wewox.pagecurl.page.Edge
import eu.wewox.pagecurl.page.PageCurl
import eu.wewox.pagecurl.page.PageCurlState
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h780dp-mdpi")
@OptIn(ExperimentalPageCurlApi::class, ExperimentalRoborazziApi::class)
class ArchivePolishTest {
    @get:Rule val compose = createComposeRule()

    @Test fun allThemeCombinationsAndCustomGrayKeepReadableInk() {
        for (dark in listOf(false, true)) for (primary in 0..4) for (secondary in 0..4) {
            val cs = paperColorScheme(dark, primary, secondary)
            with(cs) {
                val pairs = listOf(
                    onPrimary to this.primary, onSecondary to this.secondary, onTertiary to tertiary,
                    onPrimaryContainer to primaryContainer, onSecondaryContainer to secondaryContainer,
                    onTertiaryContainer to tertiaryContainer, onErrorContainer to errorContainer,
                    onError to error, onSurface to surface, onBackground to background,
                    inverseOnSurface to inverseSurface, this.primary to background, this.secondary to background,
                    tertiary to background, error to background
                )
                pairs.forEach { (fg, bg) ->
                    assertTrue("${themeTextContrast(fg,bg)}: $fg on $bg", themeTextContrast(fg, bg) >= 4.5f)
                }
                assertNotEquals(outlineVariant, surfaceContainerHighest)
                assertNotEquals(Color(0xFFE8DEF8), secondaryContainer)
            }
        }
        for (v in 0..255) {
            val color = Color(v, v, v)
            assertTrue(themeTextContrast(color.onColor(), color) >= 4.5f)
        }
    }

    @Test fun directionalVelocityAndIconMeaning() {
        assertEquals(3f, dockSlotVelocity(300f, 100f, LayoutDirection.Ltr))
        assertEquals(-3f, dockSlotVelocity(300f, 100f, LayoutDirection.Rtl))
        assertEquals(5f, dockSlotVelocity(4000f, 100f, LayoutDirection.Ltr))
        assertEquals(0f, dockSlotVelocity(Float.NaN, 100f, LayoutDirection.Rtl))
        assertEquals(WenkuSymbol.Muted, wenkuSymbolForIconName("Outlined.VolumeOff"))
        assertEquals(WenkuSymbol.RemoveCircle, wenkuSymbolForIconName("Filled.Remove"))
        assertEquals(WenkuSymbol.Delete, wenkuSymbolForIconName("Filled.Delete"))
    }

    @Test fun compactSliderHasAccessibleHeightAndRangeAction() {
        var output = 0f
        compose.setContent {
            MyApplicationTheme { CialloCrystalSlider(0f, { output = it }, Modifier.testTag("range"), variant = CrystalSliderVariant.Compact) }
        }
        compose.onNodeWithTag("range").assertHeightIsEqualTo(48.dp)
        compose.onNode(hasProgressBarRangeInfo(androidx.compose.ui.semantics.ProgressBarRangeInfo(0f, 0f..1f, 0)))
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(.7f) }
        compose.runOnIdle { assertEquals(.7f, output, .0001f) }
    }

    @Test fun movingTheFoldRetainsPageIdentityAndDrawsBothDirections() {
        val state = PageCurlState(initialCurrent = 1)
        val mounts = IntArray(3)
        val disposals = IntArray(3)
        compose.setContent {
            PageCurl(count = 3, state = state, modifier = Modifier.size(200.dp, 280.dp).testTag("page")) { page ->
                DisposableEffect(page) {
                    mounts[page]++
                    onDispose { disposals[page]++ }
                }
                Box(Modifier.fillMaxSize().background(listOf(Color.Blue, Color.Red, Color.Green)[page]))
            }
        }
        compose.waitForIdle()
        val mountBaseline = mounts.clone()
        val disposeBaseline = disposals.clone()
        val scene = compose.runOnIdle { checkNotNull(state.internalState) }
        fun frame(x: Float, forward: Boolean) {
            compose.runOnIdle {
                runBlocking {
                    val edge = Edge(Offset(x, 0f), Offset(x, 280f))
                    if (forward) scene.forward.snapTo(edge) else scene.backward.snapTo(edge)
                }
            }
            compose.waitForIdle()
        }
        fun pixel(label: String, x: Int): Int {
            val output = File("build/reports/archive-polish/$label.png")
            requireNotNull(output.parentFile).mkdirs()
            compose.onNodeWithTag("page").captureRoboImage(output.absolutePath,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            return android.graphics.BitmapFactory.decodeFile(output.absolutePath).getPixel(x, 140)
        }
        assertEquals(android.graphics.Color.RED, pixel("idle", 180))
        for (i in 1..10) frame(200f - 15f * i, true)
        assertEquals(android.graphics.Color.GREEN, pixel("forward", 180))
        frame(200f, true)
        for (i in 1..10) frame(15f * i, false)
        assertEquals(android.graphics.Color.BLUE, pixel("backward", 20))
        frame(0f, false)
        assertEquals(android.graphics.Color.RED, pixel("restored", 180))
        assertArrayEquals(mountBaseline, mounts)
        assertArrayEquals(disposeBaseline, disposals)
    }

    @Test fun pageReleaseMatchesVelocityAndNeverReversesTheLastInch() {
        for (sign in listOf(-1f, 1f)) {
            val slow = releasePageSpec(500f * sign, 1000f, 0f, 300)
            val fast = releasePageSpec(500f * sign, 1000f, 2400f * sign, 300)
            val short = releasePageSpec(100f * sign, 1000f, sign * 25000f, 300)
            assertTrue(fast.easing.transform(.01f) > slow.easing.transform(.01f))
            assertTrue(short.durationMillis < fast.durationMillis)
            for (spec in listOf(slow, fast, short)) {
                var previous = 0f
                for (i in 0..100) {
                    val current = spec.easing.transform(i / 100f)
                    assertTrue(current in previous..1f)
                    previous = current
                }
                assertEquals(1f, previous, .00001f)
            }
        }
    }

    @Test fun diagonalZoomCoastsAlongTheOtherAxisAfterHittingTheRightWall() {
        val state = ComicZoomState().apply {
            scale = 3f
            containerSize = Size(320f, 600f)
            contentSize = containerSize
            offsetX = 319f
        }
        lateinit var scope: CoroutineScope
        compose.setContent { scope = rememberCoroutineScope() }
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { scope.launch { state.fling(Offset(2300f, 1500f), Density(1f)) } }
        compose.mainClock.advanceTimeBy(64)
        val nearWall = compose.runOnIdle { state.offsetY }
        compose.mainClock.advanceTimeBy(112)
        compose.runOnIdle {
            assertTrue(state.offsetY > nearWall + 10f)
            assertTrue(state.offsetX in 319f..326f)
        }
        compose.mainClock.advanceTimeBy(3000)
        compose.runOnIdle { assertEquals(320f, state.offsetX, .01f) }
        compose.mainClock.autoAdvance = true
    }

    @Test fun chartAxisHitTestingAndScrubbingAreAccessible() {
        assertEquals(0, chartSlot(-1f, 300, 24, true))
        assertEquals(12, chartSlot(150f, 300, 24, true))
        assertEquals(23, chartSlot(300f, 300, 24, true))
        assertEquals(1, chartSlot(9f, 130, 14, false))
        val now = java.util.Calendar.getInstance()
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(now.time)
        val stamp = now.timeInMillis
        val session = ReadingSession(bookId = 1, bookTitle = "测试", dateStr = date,
            startTimeMs = stamp - 125000L, endTimeMs = stamp, durationSeconds = 125L, startHour = now.get(11))
        compose.setContent {
            MyApplicationTheme { ReadingTrendCard(mapOf(date to 125L), listOf(session)) }
        }
        val trend = compose.onNodeWithTag("reading_trend_scrub")
        trend.performTouchInput { swipeRight() }
        compose.onNodeWithText("$date · 00:02:05").assertExists()
        trend.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0f) }
        compose.onNodeWithText("00:00:00", substring = true).assertExists()
        compose.onNodeWithTag("reading_hour_scrub").performTouchInput { swipeLeft() }
        compose.onNodeWithText("0:00 – 1:00", substring = true).assertExists()
    }

    @Test fun shelfOffersAllBooksAndManagementWithoutOpeningTheFocusedBook() {
        val books = (1..61).map { Book(id = it, title = "文库第$it 卷", author = "作者", filePath = "") }
        var opens = 0
        var managed = 0
        var grid = false
        compose.setContent {
            MyApplicationTheme {
                ArchiveShelf(books, { opens++ }, modifier = Modifier.testTag("shelf"),
                    initialIndex = 0, onManage = { managed = it.id }, onShowAll = { grid = true })
            }
        }
        compose.onNodeWithContentDescription("管理").performClick()
        compose.onNodeWithText("仅显示前 60 本，切换网格查看全部").performClick()
        compose.runOnIdle {
            assertEquals(1, managed)
            assertEquals(0, opens)
            assertTrue(grid)
        }
        compose.mainClock.autoAdvance = false
        val surface = compose.onNodeWithTag("shelf")
        surface.performTouchInput {
            swipe(Offset(width * .9f, height * .3f), Offset(width * .1f, height * .3f), durationMillis = 120)
        }
        compose.mainClock.advanceTimeBy(48L)
        surface.performTouchInput { click(Offset(width * .5f, height * .3f)) }
        compose.mainClock.advanceTimeBy(2000L)
        compose.runOnIdle { assertEquals(0, opens) }
        compose.mainClock.autoAdvance = true
    }

    @Test fun metadataAndGeneratedClothAreStable() {
        assertNull(languageName("und"))
        assertNotEquals("zh-hans", languageName("zh-hans"))
        assertEquals(languageName("zh_Hans"), languageName("zh-hans"))
        assertEquals(coverCloth("  纸墨 "), coverCloth("纸墨"))
        assertEquals(9, (1..150).map { coverCloth("测试第$it 册") }.distinct().size)
    }

    @Test fun quoteCardKeepsTheOriginalRangeAndPreview() {
        var mark: String? = null
        compose.setContent {
            MyApplicationTheme {
                ReaderSelectionSheet(ReaderTextSelection("寒夜客来茶当酒", 2, 4, 10), "书名", "章节",
                    onDismiss = {}, onDictionary = {}, onMark = { a, b, text, _, line -> mark = "$a:$b:$text:$line" })
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("摘录预览").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("添加批注").performClick()
        compose.onNodeWithText("下划线").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("12:14:客来:true", mark) }
    }
}
