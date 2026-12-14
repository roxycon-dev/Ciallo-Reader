package com.example.ui.wenku

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.components.paperComposable
import com.example.ui.components.paperPageEnter
import com.example.ui.components.paperPageExit
import com.example.ui.components.paperPagePopEnter
import com.example.ui.components.paperPagePopExit
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Drive the actual Compose dispatcher; assertions on progress alone miss a displaced layer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34, 35], qualifiers = "w360dp-h780dp-mdpi")
class PredictiveSurfaceTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var back: OnBackPressedDispatcher

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun seek(fraction: Float, edge: Int = BackEventCompat.EDGE_LEFT) {
        compose.runOnIdle {
            back.dispatchOnBackStarted(BackEventCompat(0f, 50f, 0f, edge))
            back.dispatchOnBackProgressed(BackEventCompat(100f, 50f, fraction, edge))
        }
        compose.mainClock.advanceTimeBy(64)
    }

    private fun finish(commit: Boolean) {
        compose.runOnIdle {
            if (commit) back.onBackPressed() else back.dispatchOnBackCancelled()
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeBy(900)
        compose.waitForIdle()
    }

    @Test fun secondaryPageLetsNavHostSeekCancelAndPop() {
        lateinit var nav: NavHostController
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            nav = rememberNavController()
            NavHost(
                navController = nav, startDestination = "home",
                enterTransition = { paperPageEnter(false) }, exitTransition = { paperPageExit(false) },
                popEnterTransition = { paperPagePopEnter(false) }, popExitTransition = { paperPagePopExit(false) }
            ) {
                composable("home") { Box(Modifier.fillMaxSize().testTag("home")) }
                paperComposable("detail", nav) { Box(Modifier.fillMaxSize().testTag("detail")) }
            }
        }
        compose.runOnIdle { nav.navigate("detail") }
        settle()
        val atRest = bounds("detail")
        seek(.25f)
        val preview = bounds("detail")
        assertTrue("NavHost did not seek: " + preview, preview.left > atRest.left)
        assertTrue(bounds("home").right > atRest.width / 2)
        finish(false)
        assertEquals(atRest, bounds("detail"))
        compose.runOnIdle { assertEquals("detail", nav.currentDestination?.route) }
        seek(.7f)
        finish(true)
        compose.runOnIdle { assertEquals("home", nav.currentDestination?.route) }
        compose.onNodeWithTag("detail").assertDoesNotExist()
    }

    @Test fun readerShrinksFromEitherEdgeAndKeepsReleasePoseThroughCoverFade() {
        val motion = ReaderReturnMotion()
        val closing = mutableStateOf(false)
        val released = mutableListOf<ReaderReturnPose?>()
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            ReaderBackSurface(motion, true, closing.value, onBack = {
                released += motion.release()
                closing.value = true
            }) { Box(Modifier.fillMaxSize().testTag("page")) }
        }
        settle()
        val start = bounds("page")
        seek(.6f, BackEventCompat.EDGE_RIGHT)
        assertEquals(.6f, motion.progress, .001f)
        assertEquals(-1f, motion.direction, 0f)
        val right = bounds("page")
        assertTrue(right.width < start.width && right.center.x < start.center.x)
        finish(false)
        assertTrue(released.isEmpty())
        assertEquals(0f, motion.progress, .001f)
        assertEquals(start, bounds("page"))
        seek(.6f)
        assertTrue(bounds("page").center.x > start.center.x)
        finish(true)
        val pose = checkNotNull(released.single())
        assertEquals(.6f, pose.at(1f), .001f)
        assertEquals(.6f, pose.at(1f - CLOSE_FADE_IN), .001f)
        assertEquals(0f, pose.at(0f), .001f)
        finish(true)
        assertEquals(1, released.size)
    }

    @Config(sdk = [28, 33, 35])
    @Test fun innerEditorTakesPrecedenceAndReducedMotionStillReturns() {
        val motion = ReaderReturnMotion()
        val editor = mutableStateOf(true)
        var exits = 0
        var edits = 0
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            ReaderBackSurface(motion, false, false, onBack = { exits++ }) {
                BackHandler(enabled = editor.value) { edits++; editor.value = false }
                Box(Modifier.fillMaxSize().testTag("page"))
            }
        }
        settle()
        finish(true)
        assertEquals(false, editor.value)
        assertEquals(0, exits)
        if (android.os.Build.VERSION.SDK_INT >= 34) seek(.8f)
        assertEquals(0f, motion.progress, 0f)
        finish(true)
        compose.runOnIdle { assertEquals(1, edits); assertEquals(1, exits) }
    }

    @Test fun sheetFollowsEdgeSpringsBackAndCommitsOnce() {
        val visible = mutableStateOf(true)
        var closes = 0
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            MyApplicationTheme {
                WenkuSheetHost(visible.value, null, onDismiss = { visible.value = false; closes++ }) {
                    Box(Modifier.fillMaxWidth().height(144.dp).testTag("sheet"))
                }
            }
        }
        settle()
        val start = bounds("sheet")
        seek(.55f)
        assertTrue(bounds("sheet").top > start.top + 10f)
        finish(false)
        assertEquals(0, closes)
        assertEquals(start, bounds("sheet"))
        seek(.85f)
        finish(true)
        assertEquals(1, closes)
        compose.onNodeWithTag("sheet").assertDoesNotExist()
    }

    private fun insets(height: Int) = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 20))
        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height)).build()

    @Config(sdk = [30, 35])
    @Test fun keyboardMovesOnlyThePaintLayerAndConsumesBackBeforeSheet() {
        val ime = SheetImeMotion()
        var measures = 0
        var compositions = 0
        var closes = 0
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            MyApplicationTheme {
                CompositionLocalProvider(LocalSheetIme provides ime) {
                    WenkuSheetHost(true, null, onDismiss = { closes++ }) {
                        SideEffect { compositions++ }
                        Box(Modifier.fillMaxWidth().height(120.dp).testTag("ime").layout { measurable, constraints ->
                            measures++
                            val p = measurable.measure(constraints)
                            layout(p.width, p.height) { p.place(0, 0) }
                        })
                    }
                }
            }
        }
        settle()
        val start = bounds("ime").top
        val opening = WindowInsetsAnimationCompat(WindowInsetsCompat.Type.ime(), null, 200L)
        compose.runOnIdle { ime.onPrepare(opening); ime.apply(insets(220)) }
        compose.mainClock.advanceTimeBy(48)
        assertEquals(start, bounds("ime").top, 1f)
        val before = measures to compositions
        for (height in listOf(70, 120, 180, 220)) {
            compose.runOnIdle { ime.onProgress(insets(height), mutableListOf(opening)) }
            compose.mainClock.advanceTimeBy(32)
            assertEquals(start - (height - 20), bounds("ime").top, 1f)
            assertEquals(before, measures to compositions)
        }
        finish(true)
        assertEquals(0, closes)
        val closing = WindowInsetsAnimationCompat(WindowInsetsCompat.Type.ime(), null, 200L)
        compose.runOnIdle {
            ime.onPrepare(closing)
            ime.apply(insets(0))
            ime.onProgress(insets(120), mutableListOf(closing))
            ime.onEnd(opening)
        }
        compose.mainClock.advanceTimeBy(32)
        assertEquals(start - 100, bounds("ime").top, 1f)
        compose.runOnIdle { ime.onEnd(closing) }
        compose.mainClock.advanceTimeBy(32)
        assertEquals(start, bounds("ime").top, 1f)
        assertEquals(.5f, imeAnimationProgress(120, 0, 220, 20), .001f)
        assertEquals(.5f, imeAnimationProgress(120, 220, 0, 20), .001f)
        assertEquals(0f, imeAnimationProgress(10, 10, 10, 20), 0f)
        finish(true)
        assertEquals(1, closes)
    }
}
