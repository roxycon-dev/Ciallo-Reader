package com.example.ui.components

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class MotionQualityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    // Count every AndroidView interop holder, not just a particular legacy widget type.
    private fun nativeControls(view: View): Int {
        var cls: Class<*>? = view.javaClass
        while (cls != null) {
            if (cls.name == "androidx.compose.ui.viewinterop.AndroidViewHolder") return 1
            cls = cls.superclass
        }
        return if (view is ViewGroup) (0 until view.childCount).sumOf { nativeControls(view.getChildAt(it)) } else 0
    }

    @Test fun allQualityTiersKeepControlActionsWithoutAndroidViews() {
        var quality by mutableStateOf(RenderQuality.MID)
        var selected by mutableIntStateOf(0)
        var value by mutableFloatStateOf(.25f)
        var checked by mutableStateOf(false)
        var clicks = 0
        compose.setContent { MaterialTheme {
            CompositionLocalProvider(LocalRenderQuality provides quality) {
                Column {
                    CialloCrystalSlider(value, { value = it }, formatLabel = { "value:$it" })
                    SegmentedPillSelector(listOf(0 to "First", 1 to "Second"), selected, { selected = it })
                    AppSwitch(checked, { checked = it }, Modifier.testTag("switch"))
                    AppActionButton("Action", { clicks++ })
                }
            }
        } }
        for (tier in RenderQuality.entries) {
            compose.runOnIdle { quality = tier }
            compose.waitForIdle()
            compose.runOnIdle { assertEquals(0, nativeControls(compose.activity.window.decorView)) }
            compose.onNodeWithText("Second").performClick()
            compose.onNodeWithTag("switch").performClick()
            compose.onNodeWithText("Action").performClick()
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
                .performSemanticsAction(SemanticsActions.SetProgress) { it(.75f) }
            compose.runOnIdle { assertEquals(1, selected); assertEquals(.75f, value, .001f) }
        }
        assertEquals(5, clicks)
        assertTrue(checked)
    }

    @Test fun switchingTiersKeepsValuesAndReleasesNativeRenderers() {
        var quality by mutableStateOf(RenderQuality.HIGH)
        var value by mutableFloatStateOf(.4f)
        var selected by mutableIntStateOf(1)
        var callbacks = 0
        compose.setContent { MaterialTheme {
            CompositionLocalProvider(LocalRenderQuality provides quality) {
                Column {
                    CialloCrystalSlider(value, { value = it; callbacks++ })
                    SegmentedPillSelector(listOf(0 to "First", 1 to "Second"), selected, { selected = it; callbacks++ })
                }
            }
        } }
        for (tier in RenderQuality.entries.reversed() + RenderQuality.HIGH) {
            compose.runOnIdle { quality = tier }
            compose.waitForIdle()
            compose.runOnIdle {
                assertEquals(0, nativeControls(compose.activity.window.decorView))
                assertEquals(.4f, value, 0f)
                assertEquals(1, selected)
                assertEquals(0, callbacks)
            }
        }
    }

    @Test fun crystalRangeStillEnforcesItsMinimumGapOnMidTier() {
        var start by mutableFloatStateOf(.2f)
        var end by mutableFloatStateOf(.8f)
        compose.setContent { MaterialTheme {
            CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                CialloCrystalSlider(start, {}, variant = CrystalSliderVariant.Range, rangeEnd = end, minGap = .2f, onRangeChange = { a, b -> start = a; end = b })
            }
        } }
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))[0]
            .performSemanticsAction(SemanticsActions.SetProgress) { it(.75f) }
        compose.runOnIdle {
            assertEquals(.6f, start, .001f)
            assertTrue(end - start >= .1999f)
            assertEquals(.8f, end, .001f)
        }
    }

    @Test fun loweringQualityWhilePaperIsOpenUsesAnOrdinaryExit() {
        var quality by mutableStateOf(RenderQuality.HIGH)
        val state = MutableTransitionState(false)
        var life: PaperLifecycle? = null
        compose.setContent { MaterialTheme {
            CompositionLocalProvider(LocalRenderQuality provides quality) {
                PullOutVisibility(state) {
                    val owner = LocalPaperOwner.current
                    SideEffect { life = owner }
                    Text("Paper content")
                }
            }
        } }
        compose.runOnIdle {
            PullOutSources.activate(PullOutSource().apply { bounds = Rect(20f, 20f, 120f, 70f) })
            state.targetState = true
        }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(requireNotNull(life).softPaper); quality = RenderQuality.MID }
        compose.waitForIdle()
        compose.runOnIdle { assertFalse(requireNotNull(life).softPaper); state.targetState = false }
        compose.waitForIdle()
        compose.onNodeWithText("Paper content").assertDoesNotExist()
        compose.runOnIdle { assertTrue(requireNotNull(life).closed) }
    }

    @Test fun backdropFollowsPaperWithoutRecomposingTheContents() {
        val life=PaperLifecycle();var show by mutableStateOf(true);var compositions=0
        val decor=compose.activity.window.decorView
        compose.setContent { MaterialTheme {
            if(show) CompositionLocalProvider(LocalPaperBackdropOwner provides life) {
                GlassDialogWindowEffect(compose.activity,20f)
                SideEffect { compositions++ }
                Text("Stable backdrop content")
            }
        } }
        compose.waitForIdle();val initial=compositions
        for(progress in listOf(0f,.2f,.5f,1f,.7f,.3f,.01f,0f)) {
            compose.runOnIdle { life.progress=progress }
            compose.waitForIdle()
            compose.runOnIdle {
                assertEquals(paperBackdropProgress(progress)*20f,GlassWindowBlur.radius(decor),.251f)
                assertEquals(initial,compositions)
            }
        }
        compose.runOnIdle { life.progress=1f };compose.waitForIdle()
        compose.runOnIdle { show=false };compose.waitForIdle()
        compose.runOnIdle { assertEquals(0f,GlassWindowBlur.radius(decor),0f) }
    }
    @Test fun closingAChildKeepsTheParentsBlurUntilItsOwnExit() {
        val decor=compose.activity.window.decorView;val parent=Any();val child=Any()
        compose.runOnUiThread {
            try {
                GlassWindowBlur.acquire(decor,parent,18f)
                GlassWindowBlur.acquire(decor,child,24f)
                assertEquals(24f,GlassWindowBlur.radius(decor),0f)
                GlassWindowBlur.acquire(decor,child,10f)
                assertEquals(18f,GlassWindowBlur.radius(decor),0f)
                GlassWindowBlur.release(decor,child)
                assertEquals(18f,GlassWindowBlur.radius(decor),0f)
                GlassWindowBlur.acquire(decor,parent,5f)
                assertEquals(5f,GlassWindowBlur.radius(decor),0f)
                GlassWindowBlur.acquire(decor,parent,0f)
                assertEquals(0f,GlassWindowBlur.radius(decor),0f)
            } finally { GlassWindowBlur.release(decor,child);GlassWindowBlur.release(decor,parent) }
        }
    }
}
