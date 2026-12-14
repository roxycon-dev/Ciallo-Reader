package com.example.god

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RenderNode
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.ProvideMotion
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GodFoilVisibilityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val books = listOf(GodMomentEntity(id = 1, bookTitle = "归帆", chapterNumber = 7))

    @Test fun aComposedButFullyClippedStatisticsCardStopsObservingUntilItReturns() {
        val fixture = FoilSensorFixture(compose.activity)
        lateinit var scroll: ScrollState
        compose.setContent {
            MyApplicationTheme {
                ProvideMotion(reduceMotion = false, hapticsEnabled = false) {
                    scroll = rememberScrollState()
                    Column(Modifier.fillMaxWidth().height(360.dp).verticalScroll(scroll)) {
                        GodRankingCard(
                            books, GodRankingStyle.PODIUM, gyroEnabled = true,
                            onOpenAll = {}, onItemClick = {}, onEdit = {}, onDelete = {}
                        )
                        Spacer(Modifier.height(1200.dp))
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(800)
        compose.runOnIdle {
            assertEquals(1, fixture.listeners)
            scroll.dispatchRawDelta(850f)
        }
        compose.mainClock.advanceTimeBy(160)
        compose.runOnIdle {
            assertEquals(0, fixture.listeners)
            scroll.dispatchRawDelta(-850f)
        }
        compose.mainClock.advanceTimeBy(160)
        compose.runOnIdle { assertEquals(1, fixture.listeners) }
    }

    @Test fun highQualityHeaderSurvivesSoftwareCaptureAndStillRecordsToHardware() {
        compose.setContent {
            MyApplicationTheme {
                ProvideMotion(reduceMotion = false, hapticsEnabled = false) {
                    CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH) {
                        GodRankingScreen(books, GodRankingStyle.VINYL_SHELF, false, {}, {}, {}, {})
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(900)
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            // A share/screenshot may ask a hardware window to draw into a Bitmap.
            // Switching canvases must neither throw nor permanently hide the page.
            fun checkSoftwareCapture() {
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                try {
                    view.draw(Canvas(bitmap))
                    val palette = mutableSetOf<Int>()
                    for (y in 0 until bitmap.height step 7) for (x in 0 until bitmap.width step 7) {
                        palette += bitmap.getPixel(x, y)
                    }
                    assertTrue("Only the background was captured", palette.size > 45)
                } finally {
                    bitmap.recycle()
                }
            }
            checkSoftwareCapture()
            val display = RenderNode("foil-ranking")
            val target = display.beginRecording(view.width, view.height)
            try {
                assertTrue(target.isHardwareAccelerated)
                view.draw(target)
            } finally {
                display.endRecording()
            }
            assertTrue(display.hasDisplayList())
            display.discardDisplayList()
            checkSoftwareCapture()
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h710dp-320dpi")
    fun compactEnglishCardKeepsItsActionTwoTitleLinesAndReadableRanks() {
        val previous = AppLocale.language
        val fixture = FoilSensorFixture(compose.activity)
        var quality by mutableStateOf(RenderQuality.LOW)
        val entries = List(4) { n ->
            GodMomentEntity(id = n + 1L, bookId = "synthetic-$n", titleIsCustom = true,
                title = "A Long Story of Three Heroes $n", rating = 5f - n * .5f)
        }
        var clicks = 0
        fun textLayout(text: String): TextLayoutResult {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            return results.single()
        }
        try {
            AppLocale.language = AppLanguage.EN
            compose.setContent {
                MyApplicationTheme {
                    ProvideMotion(reduceMotion = false, hapticsEnabled = false) {
                        CompositionLocalProvider(
                            LocalRenderQuality provides quality,
                            LocalDensity provides Density(LocalDensity.current.density, 1.5f),
                        ) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp)) {
                                GodRankingCard(entries, GodRankingStyle.PODIUM, gyroEnabled = true,
                                    onOpenAll = { clicks++ }, onItemClick = {}, onEdit = {}, onDelete = {})
                            }
                        }
                    }
                }
            }
            compose.mainClock.advanceTimeBy(800)
            val action = textLayout("View all")
            assertTrue(action.size.width > 0)
            assertEquals(1, action.lineCount)
            assertFalse(action.isLineEllipsized(0))
            val heading = textLayout("Highlight ranking")
            assertTrue(heading.lineCount in 1..2)
            assertFalse(heading.didOverflowHeight)
            for (item in entries.take(3)) {
                val label = textLayout(item.title)
                assertEquals(2, label.lineCount)
                assertTrue(label.getLineBottom(1) <= label.size.height + 1f)
            }
            assertFalse(textLayout("3").didOverflowHeight)
            compose.onNode(hasClickAction() and hasText("View all")).assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
            compose.runOnIdle {
                assertEquals(1, clicks)
                assertEquals(0, fixture.listeners)
            }
            for (q in listOf(RenderQuality.MID, RenderQuality.LOW, RenderQuality.HIGH, RenderQuality.MINIMAL)) {
                compose.runOnIdle { quality = q }
                compose.runOnIdle { assertEquals(if (q.decorativeEffects) 1 else 0, fixture.listeners) }
            }
        } finally {
            compose.runOnIdle { AppLocale.language = previous }
        }
    }
}
