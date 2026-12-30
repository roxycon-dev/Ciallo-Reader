package com.example.ui.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w393dp-h873dp")
class ReaderTocFastScrollerTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun mathThresholdsAndMappingsBehaveCorrectly() {
        assertFalse(TocFastScrollerMath.isScrollable(5, 5, canScrollForward = true, canScrollBackward = false))
        assertFalse(TocFastScrollerMath.isScrollable(20, 20, canScrollForward = false, canScrollBackward = false))
        assertTrue(TocFastScrollerMath.isScrollable(912, 12, canScrollForward = true, canScrollBackward = false))

        assertEquals(0f, TocFastScrollerMath.scrollFractionFromList(912, 0, 0, 1200, 100f, true, false), 0.001f)
        assertEquals(1f, TocFastScrollerMath.scrollFractionFromList(912, 900, 0, 1200, 100f, false, true), 0.001f)
        assertEquals(0.5f, TocFastScrollerMath.scrollFractionFromList(912, 450, 0, 1200, 100f, true, true), 0.01f)

        assertEquals(0 to 0, TocFastScrollerMath.scrollTargetForFraction(0f, 912, 1200, 100f))
        assertEquals(450 to 0, TocFastScrollerMath.scrollTargetForFraction(0.5f, 912, 1200, 100f))
        assertEquals(911 to 0, TocFastScrollerMath.scrollTargetForFraction(1f, 912, 1200, 100f))

        assertEquals(0, TocFastScrollerMath.previewIndexForFraction(0f, 912))
        assertEquals(456, TocFastScrollerMath.previewIndexForFraction(0.5f, 912))
        assertEquals(911, TocFastScrollerMath.previewIndexForFraction(1f, 912))

        assertEquals(0f, TocFastScrollerMath.fractionFromTouchY(10f, 500f, 100f, 50f), 0.001f)
        assertEquals(0.5f, TocFastScrollerMath.fractionFromTouchY(250f, 500f, 100f, 50f), 0.001f)
        assertEquals(1f, TocFastScrollerMath.fractionFromTouchY(600f, 500f, 100f, 50f), 0.001f)
        // Grab offset preservation: dragging from exact thumb grab point produces 0.25f.
        assertEquals(0.25f, TocFastScrollerMath.fractionFromTouchY(120f, 500f, 100f, 20f), 0.001f)
    }

    @Test
    fun fastScrollerHidesForShortListAndScrubsLongListWithBubble() {
        var chapterCount by mutableStateOf(5)
        lateinit var listState: LazyListState
        compose.setContent {
            MaterialTheme {
                listState = rememberLazyListState()
                val chapters = (1..chapterCount).map { "第${it}章 测试标题" }
                Box(Modifier.fillMaxWidth().height(500.dp)) {
                    TocFastScrollContainer(
                        listState = listState,
                        itemCount = chapters.size,
                        labelForIndex = { idx -> chapters.getOrNull(idx).orEmpty() },
                    ) {
                        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                            itemsIndexed(chapters) { _, title ->
                                Text(
                                    text = title,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .padding(horizontal = 16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        compose.onNodeWithTag("toc_fast_scroller").assertDoesNotExist()

        compose.runOnIdle { chapterCount = 912 }
        compose.waitForIdle()
        val scroller = compose.onNodeWithTag("toc_fast_scroller")
        scroller.assertIsDisplayed()

        scroller.performTouchInput {
            down(Offset(width / 2f, height * 0.1f))
            moveTo(Offset(width / 2f, height * 0.85f))
        }
        compose.waitForIdle()
        compose.onNodeWithTag("toc_fast_scroller_bubble").assertIsDisplayed()
        assertTrue(
            "Expected fast scroller to jump deep into 912 chapters, got ${listState.firstVisibleItemIndex}",
            listState.firstVisibleItemIndex > 500,
        )

        scroller.performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithTag("toc_fast_scroller_bubble").assertDoesNotExist()
    }
}
