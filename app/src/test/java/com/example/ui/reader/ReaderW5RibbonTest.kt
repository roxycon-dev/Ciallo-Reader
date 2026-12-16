package com.example.ui.reader

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.pageturn.PageCurlReaderContainer
import com.example.ui.pageturn.PageTurnContainer
import com.example.ui.pageturn.PageTurnType
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderW5RibbonTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun ribbonDoesNotStealChapterPullsAndItsExtensionIsNonLinearAndBounded() {
        for (density in listOf(1f, 1.5f, 2f, 3.5f)) {
            val width = (360 * density).toInt()
            val height = (780 * density).toInt()
            assertTrue(bookmarkHit(336 * density, 60 * density, width, height, density, true))
            assertFalse(bookmarkHit(180 * density, 60 * density, width, height, density, true))
            assertFalse(bookmarkHit(350 * density, 120 * density, width, height, density, false))
        }
        assertEquals(0f, ribbonExtension(Float.NaN), 0f)
        assertTrue(ribbonExtension(1f) > ribbonExtension(2f) * .5f)
        var last = 0f
        for (x in 0..1000) {
            val h = ribbonExtension(x / 100f)
            assertTrue(h in last..92f)
            last = h
        }
    }

    @Test fun everyModeSharesOnePhysicalThresholdAndCancellationPolicy() {
        var mode by mutableStateOf(PageTurnType.COVER)
        var marked by mutableStateOf(false)
        var generation by mutableIntStateOf(0)
        var toggleCount = 0
        var unexpected = 0
        val toggle = { toggleCount++; marked = !marked }
        val wrong: () -> Unit = { unexpected++ }
        val page: @Composable () -> Unit = { Box(Modifier.fillMaxSize()) }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH, LocalReduceMotion provides true) {
                    key(mode) {
                        if (mode == PageTurnType.SIMULATE) PageCurlReaderContainer(
                            currentContent = page, nextContent = {}, prevContent = {}, menuVisible = false,
                            onNextPage = wrong, onPrevPage = wrong, onClickCenter = wrong,
                            onToggleBookmark = toggle, isCurrentBookmarked = marked, pageKey = generation,
                            modifier = Modifier.testTag("page"),
                        ) else PageTurnContainer(
                            pageTurnMode = mode.id, pageKey = generation, currentContent = page,
                            nextContent = {}, prevContent = {}, onNextPage = wrong, onPrevPage = wrong,
                            onClickCenter = wrong, onClickLeft = wrong, onClickRight = wrong,
                            isBookmarked = marked, onToggleBookmark = toggle, modifier = Modifier.testTag("page"),
                        )
                    }
                }
            }
        }
        val target = compose.onNodeWithTag("page")
        fun pull(dp: Int, atRight: Boolean = true) = target.performTouchInput {
            down(Offset(if (atRight) width - 24.dp.toPx() else centerX, 22.dp.toPx()))
            moveBy(Offset(0f, dp.dp.toPx()), 80)
        }
        PageTurnType.entries.forEachIndexed { idx, type ->
            compose.runOnIdle { mode = type }
            // A near-diagonal pull is neither a turn nor a bookmark. A vertical pull
            // that veers horizontally must cancel, never hand the same finger to curl.
            target.performTouchInput {
                down(Offset(width - 24.dp.toPx(), 22.dp.toPx()))
                moveBy(Offset(-84.dp.toPx(), 100.dp.toPx()), 80)
                up()
            }
            pull(95).performTouchInput { moveBy(Offset(-158.dp.toPx(), 0f), 70); up() }
            compose.runOnIdle {
                assertEquals(type.name, 0, unexpected)
                assertEquals(type.name, idx * 2, toggleCount)
            }
            pull(79).performTouchInput { up() }
            if (type == PageTurnType.SCROLL) pull(110, false).performTouchInput { up() }
            pull(120).performTouchInput { cancel() }
            pull(96).performTouchInput { down(1, center); up(1); up(0) }
            pull(96)
            compose.runOnIdle { generation++ }
            target.performTouchInput { up() }
            pull(90).performTouchInput { moveBy(Offset(0f, -29.dp.toPx())); up() }
            compose.runOnIdle { assertEquals(type.name, idx * 2, toggleCount) }
            pull(80).performTouchInput { up() }
            compose.runOnIdle { assertTrue(type.name, marked) }
            pull(90).performTouchInput { moveBy(Offset(0f, -18.dp.toPx())); up() }
            compose.runOnIdle {
                assertFalse(type.name, marked)
                assertEquals(type.name, (idx + 1) * 2, toggleCount)
                assertEquals(type.name, 0, unexpected)
            }
        }
    }
}
