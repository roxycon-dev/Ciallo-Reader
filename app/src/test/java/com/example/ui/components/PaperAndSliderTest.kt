package com.example.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.wenku.WenkuReaderProgressSlider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class PaperAndSliderTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var value by mutableFloatStateOf(.25f)
    private var end by mutableFloatStateOf(.7f)
    private var changes = 0
    private var finishes = 0
    private val dragging = mutableListOf<Boolean>()
    private lateinit var parentScroll: androidx.compose.foundation.ScrollState
    private val slider get() = compose.onNodeWithTag("crystal")

    private fun mount(range: Boolean = false, gap: Float = 0f, steps: Int = 0, anchor: Float? = null) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHapticsEnabled provides false) {
                    val scroll = rememberScrollState()
                    SideEffect { parentScroll = scroll }
                    Column(Modifier.width(360.dp).verticalScroll(scroll)) {
                        Spacer(Modifier.height(96.dp))
                        CialloCrystalSlider(
                            value = value,
                            onValueChange = { value = it; changes++ },
                            modifier = Modifier.testTag("crystal"),
                            steps = steps,
                            variant = if (range) CrystalSliderVariant.Range else CrystalSliderVariant.Standard,
                            rangeEnd = if (range) end else null, minGap = gap,
                            onRangeChange = { a, b -> value = a; end = b; changes++ },
                            anchorValue = anchor, contentDescription = "章节",
                            onDraggingChange = { dragging += it }, onValueChangeFinished = { finishes++ },
                        )
                        Spacer(Modifier.height(1200.dp))
                    }
                }
            }
        }
    }

    @Test fun verticalScrollingDoesNotChangeTheValue() {
        mount()
        slider.performTouchInput {
            swipe(center, center + Offset(3f, -85f), 180)
        }
        compose.runOnIdle {
            assertTrue("The parent must receive vertical scroll", parentScroll.value > 0)
            assertEquals(0, changes)
            assertEquals(0, finishes)
            assertTrue(dragging.isEmpty())
        }
    }

    @Test fun nearbyThumbPressRetainsRelativeOffset() {
        value = .5f
        mount()
        slider.performTouchInput { click(center + Offset(15f, 0f)) }
        compose.runOnIdle {
            assertEquals(.5f, value, 0f)
            assertEquals(0, changes)
            assertEquals(0, finishes)
        }
    }

    @Test fun emptyTrackTapSelectsTheRequestedPosition() {
        mount()
        slider.performTouchInput { click(center) }
        compose.runOnIdle {
            assertEquals(.5f, value, .002f)
            assertEquals(1, finishes)
        }
    }

    @Test fun trackDownDoesNotMoveTheLensBeforeScrollIntentIsKnown() {
        mount()
        slider.performTouchInput { down(percentOffset(.85f, .5f)) }
        compose.runOnIdle {
            assertEquals(.25f, value, 0f)
            assertEquals(0, changes)
            assertTrue(dragging.isEmpty())
        }
        slider.performTouchInput { moveBy(Offset(0f, -65f)); cancel() }
        compose.runOnIdle { assertEquals(0, changes); assertEquals(0, finishes) }
    }

    @Test fun touchingASettlingLensDoesNotPublishItsLaggingVisualPosition() {
        value = .5f
        mount()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { value = .8f }
            compose.mainClock.advanceTimeByFrame()
            slider.performTouchInput { click(center) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.runOnIdle {
            assertEquals(.8f, value, 0f)
            assertEquals(0, changes)
            assertTrue(dragging.isEmpty())
        }
    }

    @Test fun bubbleSpaceIsNotAHiddenSeekTarget() {
        mount()
        slider.assertHeightIsEqualTo(48.dp)
        slider.performTouchInput { click(center + Offset(90f, -44f)) }
        compose.runOnIdle { assertEquals(0, changes) }
    }

    @Test fun aSecondFingerCannotTakeOverTheSlider() {
        mount()
        slider.performTouchInput {
            down(0, percentOffset(.25f, .5f))
            down(1, percentOffset(.9f, .5f))
            up(0)
            moveTo(1, percentOffset(.6f, .5f))
            up(1)
        }
        compose.runOnIdle {
            assertEquals(0, changes)
            assertEquals(0, finishes)
            assertTrue(dragging.isEmpty())
        }
    }

    @Test fun horizontalIntentAndCompletionNotifyExactlyOneDragLifecycle() {
        mount()
        slider.performTouchInput { down(percentOffset(.25f, .5f)) }
        compose.runOnIdle { assertTrue(dragging.isEmpty()) }
        slider.performTouchInput { moveTo(center); moveTo(percentOffset(.8f, .5f)); up() }
        compose.runOnIdle {
            assertTrue(value > .6f)
            assertEquals(listOf(true, false), dragging)
            assertEquals(1, finishes)
        }
    }

    @Test fun cancellationAfterPublishingCommitsOnlyOnce() {
        mount()
        slider.performTouchInput { down(percentOffset(.25f, .5f)); moveTo(percentOffset(.75f, .5f)); cancel() }
        compose.runOnIdle {
            assertTrue(changes > 0)
            assertEquals(listOf(true, false), dragging)
            assertEquals(1, finishes)
        }
    }

    @Test fun rangeLensesCannotCrossOrViolateTheMinimumGap() {
        value = .2f
        mount(range = true, gap = .15f)
        slider.performTouchInput { swipe(percentOffset(.23f, .5f), percentOffset(.95f, .5f), 200) }
        compose.runOnIdle {
            assertEquals(.55f, value, .001f)
            assertEquals(.7f, end, .001f)
            assertTrue(end - value >= .1499f)
            assertEquals(1, finishes)
        }
        compose.onNodeWithContentDescription("章节 起点").performSemanticsAction(SemanticsActions.SetProgress) { it(.1f) }
        compose.onNodeWithContentDescription("章节 终点").performSemanticsAction(SemanticsActions.SetProgress) { it(.12f) }
        compose.runOnIdle {
            assertEquals(.1f, value, .001f)
            assertEquals(.25f, end, .001f)
            assertEquals(3, finishes)
        }
    }

    @Test fun discreteSliderOnlyPublishesStopsAndEventuallySleeps() {
        value = 0f
        mount(steps = 3)
        slider.performTouchInput { click(percentOffset(.58f, .5f)) }
        compose.runOnIdle {
            assertEquals(.5f, value, .001f)
            assertEquals(1, changes)
            assertEquals(1, finishes)
        }
        compose.mainClock.advanceTimeBy(1000)
        compose.runOnIdle { assertEquals(1, changes); assertEquals(1, finishes) }
    }

    @Test fun aCollapsedRangeCanBeExpandedAgain() {
        value = .5f
        end = .5f
        mount(range = true)
        slider.performTouchInput { click(percentOffset(.9f, .5f)) }
        compose.runOnIdle { assertEquals(.5f, value, 0f); assertTrue(end > .8f) }
    }

    @Test fun verticalMotionAfterHorizontalCaptureDoesNotChangeTheRequestedValue() {
        // The old droplet bent in Y. Crystal is a straight ruler; Y may never alter the readout.
        value = .5f
        mount()
        slider.performTouchInput { down(center); moveBy(Offset(75f, 0f)) }
        val held = compose.runOnIdle { value }
        slider.performTouchInput { moveBy(Offset(0f, -18f)); moveBy(Offset(0f, 36f)); up() }
        compose.runOnIdle { assertTrue(held > .65f); assertEquals(held, value, .001f); assertEquals(1, finishes) }
    }

    @Test fun doubleTapResetsTheThumbToItsAnchor() {
        value = .5f
        mount(anchor = .25f)
        slider.performTouchInput { doubleClick(center) }
        compose.runOnIdle { assertEquals(.25f, value, .001f); assertEquals(1, finishes) }
    }

    @Test fun reverseScrubberPreviewsThenCommitsAndSupportsDirectionalKeys() {
        value = 2f
        var committed = -1f
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            MaterialTheme {
                WenkuReaderProgressSlider(
                    value = value, label = "阅读进度", format = { "页 ${it.toInt() + 1}" },
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("crystal"),
                    reverse = true, valueRange = 0f..9f, steps = 8,
                    onValueChange = { value = it }, onCommit = { committed = value; finishes++ },
                )
            }
        }
        slider.performTouchInput { down(center); moveTo(percentOffset(.03f, .5f)) }
        compose.runOnIdle { assertEquals(9f, value, 0f); assertEquals(-1f, committed, 0f) }
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(9f, committed, 0f)
            assertEquals(1, finishes)
            inputMode.requestInputMode(InputMode.Keyboard)
        }
        slider.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        slider.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle { assertEquals(8f, committed, .001f) }
        slider.performKeyInput { pressKey(Key.MoveHome) }
        compose.runOnIdle { assertEquals(0f, committed, 0f) }
        slider.performKeyInput { pressKey(Key.MoveEnd) }
        compose.runOnIdle { assertEquals(9f, committed, 0f) }
        assertEquals("页 10", slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test fun openingNeverRewarpsAWindowAfterItHasLandedFlat() {
        for (hz in listOf(30, 60, 90, 120)) {
            val spring = PaperSpring(); var previous = 0f; var flat = false
            repeat(hz * 3) {
                spring.advance(1f, true, 1f / hz)
                assertTrue(spring.position >= previous && spring.position <= 1f)
                if (flat) assertEquals(1f, spring.position, 0f)
                if (spring.position == 1f) flat = true
                previous = spring.position
            }
            assertTrue(flat); assertEquals(0f, spring.velocity, 0f)
        }
    }
    @Test fun closingUsesTheFasterSpringWithoutRebound() {
        val spring = PaperSpring().apply { position = 1f }; var previous = 1f
        repeat(240) { spring.advance(0f, false, 1f/120); assertTrue(spring.position <= previous); assertTrue(spring.position >= 0f); previous = spring.position }
        assertEquals(0f, spring.position, 0f); assertEquals(0f, spring.velocity, 0f)
    }
    @Test fun reversingTheTargetPreservesCurrentPositionAndMomentum() {
        val spring = PaperSpring(); repeat(12) { spring.advance(1f, true, 1f/120) }
        val position = spring.position; val velocity = spring.velocity
        assertTrue(position > 0f && velocity > 0f)
        spring.advance(0f, false, 0f)
        assertEquals(position, spring.position, .00001f); assertEquals(velocity, spring.velocity, .00001f)
        repeat(240) { spring.advance(0f, false, 1f/120) }; assertEquals(0f, spring.position, 0f)
    }
    @Test fun springMotionIsIndependentOfFrameSubdivision() {
        val whole = PaperSpring(); val half = PaperSpring()
        repeat(10) { whole.advance(1f, true, 1f/60); repeat(2) { half.advance(1f, true, 1f/120) } }
        assertEquals(whole.position, half.position, .00001f); assertEquals(whole.velocity, half.velocity, .0001f)
    }
    @Test fun pendingTriggerIsClaimedOnceAndCannotLeakIntoTheNextUnrelatedOverlay() {
        val source = PullOutSource().apply { bounds = Rect(10f, 10f, 80f, 60f) }
        PullOutSources.activate(source)
        assertSame(source, PullOutSources.claim())
        assertNull(PullOutSources.claim())
        PullOutSources.activate(source)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
        assertNull(PullOutSources.claim())
    }
    @Test fun disposedMenuItemReturnsToItsLivingParentTrigger() {
        val parent = PullOutSource().apply { bounds = Rect(10f, 10f, 80f, 60f) }
        val item = PullOutSource().apply { bounds = Rect(40f, 100f, 180f, 150f); this.parent = parent; disposed = true }
        PullOutSources.activate(item)
        assertSame(parent, PullOutSources.claim())
    }

    @Test fun handoffKeepsTheClickedRectForOpeningAndTheLivingParentForReturn() {
        val parent = PullOutSource().apply { bounds = Rect(10f, 10f, 80f, 60f) }
        val button = PullOutSource().apply { bounds = Rect(240f, 400f, 340f, 435f); this.parent = parent }
        val frozen = button.freezeForHandoff()
        button.disposed = true; button.bounds = Rect.Zero
        PullOutSources.activate(frozen)
        assertSame(frozen, PullOutSources.claim())
        assertEquals(Rect(240f, 400f, 340f, 435f), frozen.bounds)
        assertSame(parent, frozen.returnSource())
        assertNull(PullOutSources.claim())
    }

    @Test fun liveWarpEndpointsAreExactAndInverseRowsStayOrderedForExternalSources() {
        val geometry = PaperWarpGeometry()
        val sources = listOf(Rect(120f, -140f, 280f, -100f), Rect(120f, 720f, 280f, 760f), Rect(100f, 260f, 260f, 310f))
        for (source in sources) {
            geometry.update(400f, 600f, source, 0f, 1f); assertEquals(source, geometry.frame)
            geometry.update(400f, 600f, source, 1f, 1f); assertEquals(Rect(0f, 0f, 400f, 600f), geometry.frame)
            for (i in 0..100) {
                geometry.update(400f, 600f, source, i / 100f, 1f)
                assertTrue(geometry.frame.width > 0f && geometry.frame.height > 0f)
                var previous = -1f
                for (row in 0 until PullOutConfig.WARP_ROWS) {
                    val k = row * 4
                    assertTrue(geometry.rows[k] >= previous); previous = geometry.rows[k]
                    assertTrue(geometry.rows[k] in 0f..1f)
                    assertTrue(geometry.rows[k+2] > 0f)
                    repeat(4) { assertTrue(geometry.rows[k+it].isFinite()) }
                }
            }
        }
    }

    @Test fun liveWarpHasANarrowNeckAndReusesItsUniformStorage() {
        val geometry = PaperWarpGeometry(); val data = geometry.rows
        geometry.update(400f, 600f, Rect(140f, 270f, 260f, 310f), .5f, 1f)
        val middle = data[(PullOutConfig.WARP_ROWS / 2) * 4 + 2]
        assertTrue(middle < data[2] * .8f)
        geometry.update(400f, 600f, Rect(140f, 270f, 260f, 310f), 1f, 1f)
        assertSame(data, geometry.rows)
        for (row in 0 until PullOutConfig.WARP_ROWS) {
            assertEquals(.5f, data[row*4+1], .001f)
            assertEquals(.5f, data[row*4+2], .001f)
            assertEquals(1f, data[row*4+3], .001f)
        }
    }

}
