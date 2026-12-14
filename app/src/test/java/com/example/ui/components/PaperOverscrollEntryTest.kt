package com.example.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.example.ui.feedback.ProvideMotion
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PaperOverscrollEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var compositions = 0
    private fun list(reduce: Boolean = false, start: Boolean = true) {
        compose.setContent {
            MyApplicationTheme {
                ProvideMotion(reduceMotion = reduce, hapticsEnabled = false) {
                    SideEffect { compositions++ }
                    LazyColumn(Modifier.size(260.dp, 360.dp).testTag("list").paperOverscroll(allowStart = start)) {
                        items(40) { index ->
                            Box(Modifier.fillMaxWidth().height(68.dp).testTag("row-$index").background(Color.Red))
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun top() = compose.onNodeWithTag("row-0").fetchSemanticsNode().boundsInRoot.top
    private fun stretch() {
        compose.onNodeWithTag("list").performTouchInput {
            down(Offset(centerX, height * .15f))
            moveBy(Offset(0f, height * .16f), 32)
            moveBy(Offset(0f, height * .21f), 32)
        }
        compose.mainClock.advanceTimeByFrame()
    }

    @Test fun visibleFingerStretchResetsAfterCancelWithoutRecomposingTheList() {
        list()
        val origin = top()
        val count = compositions
        compose.mainClock.autoAdvance = false
        try {
            stretch()
            assertTrue("A drag beyond the first row should stretch the layer", top() > origin + 15f)
            compose.onNodeWithTag("list").performTouchInput { cancel() }
            compose.mainClock.advanceTimeBy(1100)
            assertEquals(origin, top(), .5f)
            assertEquals(count, compositions)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun reduceMotionLeavesTheFirstRowStationary() {
        list(reduce = true)
        val origin = top()
        stretch()
        assertEquals(origin, top(), .5f)
        compose.onNodeWithTag("list").performTouchInput { up() }
    }

    @Test fun startEdgeReservedForRefreshDoesNotStretch() {
        list(start = false)
        val origin = top()
        stretch()
        assertEquals(origin, top(), .5f)
        compose.onNodeWithTag("list").performTouchInput { up() }
    }
}
