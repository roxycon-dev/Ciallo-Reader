package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.CialloCrystalSlider
import com.example.ui.components.CrystalSliderVariant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Preserve the historical instrumentation selector; the subject now lives in a Compose dialog. */
@RunWith(AndroidJUnit4::class)
class LiquidSliderLifecycleDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun hiddenParentSuspendsFramesAndShowingItResumesTheSameView() {
        var visible by mutableStateOf(true)
        var value by mutableFloatStateOf(.25f)
        var draws = 0
        var edits = 0
        compose.setContent {
            if (visible) Dialog(onDismissRequest = { visible = false }) {
                MaterialTheme {
                    Box(Modifier.width(290.dp).graphicsLayer {}) {
                        CialloCrystalSlider(
                            value, { value = it; edits++ },
                            Modifier.testTag("slider").drawWithContent { draws++; drawContent() },
                            variant = CrystalSliderVariant.Compact,
                        )
                    }
                }
            }
        }
        val node = compose.onNodeWithTag("slider").assertIsDisplayed()
        val size = node.fetchSemanticsNode().boundsInRoot.size
        compose.runOnIdle { visible = false }
        node.assertDoesNotExist()
        val hidden = draws
        compose.runOnIdle { repeat(20) { value = .2f + it / 100f } }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertEquals(hidden, draws); visible = true }
        node.assertIsDisplayed()
        val attached = node.fetchSemanticsNode()
        assertEquals(size, attached.boundsInRoot.size)
        assertEquals(.39f, attached.config[SemanticsProperties.ProgressBarRangeInfo].current, .001f)
        compose.runOnIdle { assertTrue(draws > hidden); assertEquals(0, edits) }
        node.performTouchInput { click(percentOffset(.85f, .5f)) }
        compose.runOnIdle { assertTrue(value > .8f); assertEquals(1, edits) }
    }

    @Test fun reattachingWithoutAResizeRestartsAnInterruptedSpring() {
        var active by mutableStateOf(true)
        var current by mutableFloatStateOf(.2f)
        val events = mutableListOf<Boolean>()
        var commits = 0
        compose.setContent {
            MaterialTheme {
                if (active) CialloCrystalSlider(
                    current, { current = it }, Modifier.testTag("slider"),
                    onDraggingChange = { events.add(it) }, onValueChangeFinished = { commits++ }
                )
            }
        }
        val node = compose.onNodeWithTag("slider")
        val dimensions = node.fetchSemanticsNode().boundsInRoot.size
        node.performTouchInput { down(percentOffset(.2f, .5f)); moveTo(percentOffset(.75f, .5f)) }
        compose.runOnIdle { assertEquals(listOf(true), events); active = false }
        node.assertDoesNotExist()
        compose.onRoot().performTouchInput { cancel() }
        compose.runOnIdle {
            assertEquals(listOf(true, false), events)
            assertEquals(1, commits)
            active = true
        }
        assertEquals(dimensions, node.fetchSemanticsNode().boundsInRoot.size)
        node.performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
        compose.runOnIdle { assertEquals(.5f, current, .001f); assertEquals(2, commits) }
    }
}
