package com.example.ui

import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.RenderNode
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.components.*
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.ReleaseTangent
import com.example.ui.theme.*
import com.example.ui.wenku.WenkuSheetHost
import java.io.File
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class ReleaseMotionMathTest {
    @Test fun revealCoversEveryCornerAndRejectsUnboundedAllocation() {
        for (size in listOf(Size(360f, 720f), Size(1080f, 2400f), Size(1600f, 900f))) {
            for (point in listOf(Offset.Zero, Offset(32f, 71f), Offset(size.width, size.height))) {
                val radius = themeRevealExtent(size, point)
                for (x in listOf(0f, size.width)) for (y in listOf(0f, size.height)) {
                    assertTrue(radius > hypot(x - point.x, y - point.y))
                }
            }
        }
        assertTrue(themeRevealAllowed(1440, 3200))
        assertFalse(themeRevealAllowed(0, 1))
        assertFalse(themeRevealAllowed(Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test fun releaseTracksDirectionScalesWithUnitsAndDropsStaleSamples() {
        for (scale in listOf(1f, 150f, 450f)) {
            val tangent = ReleaseTangent()
            tangent.sample(scale * .3f, 100L)
            tangent.sample(scale * .34f, 116L)
            assertEquals(scale * 2.5f, tangent.release(scale * .34f, 120L), .003f)
            tangent.sample(scale * .3f, 132L)
            assertTrue(tangent.release(scale * .3f, 135L) < 0f)
            assertEquals(0f, tangent.release(scale * .3f, 255L), 0f)
            tangent.clear()
            tangent.sample(scale, 280L)
            tangent.sample(scale * .01f, 281L)
            assertEquals(-scale * .12f, tangent.release(scale * .01f, 281L), .003f)
            tangent.sample(Float.NaN, 282L)
            assertEquals(0f, tangent.release(scale, 283L), 0f)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppGeometryFlowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // A paused Robolectric clock leaves the parent FrameLayout's child display list
    // cached. Draw AndroidComposeView directly, so the frame reflects current state.
    private lateinit var composeSurface: android.view.View
    // Pulse only the *outer* display list when reading a paused frame. The production
    // transition receives no pixel, elapsed time or test-specific drawing logic.
    private val drawSignal = mutableIntStateOf(0)
    private fun pixelPair(): Pair<Int, Int> {
        val area = compose.onNodeWithTag("surface").fetchSemanticsNode().boundsInRoot
        return compose.runOnIdle {
            drawSignal.intValue++
            Snapshot.sendApplyNotifications()
            val view = composeSurface
            val node = RenderNode("theme-reveal-frame").apply {
                setPosition(0, 0, view.width, view.height)
            }
            val canvas = node.beginRecording(view.width, view.height)
            try { view.draw(canvas) } finally { node.endRecording() }
            // Same Native Skia readback as DrivenDockTest. The capture layer must
            // execute on a RenderNode; a software canvas cannot display it.
            val hardware = HardwareRenderer::class.java.getDeclaredMethod("createHardwareBitmap",
                RenderNode::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(null, node, view.width, view.height) as Bitmap
            val bitmap = requireNotNull(hardware.copy(Bitmap.Config.ARGB_8888, false))
            try {
                val dir = File("build/reports/crystal-reveal").apply { mkdirs() }
                File(dir, "frame-" + compose.mainClock.currentTime + ".png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.getPixel(area.left.toInt() + 32, area.top.toInt() + 36) to
                    bitmap.getPixel(area.right.toInt() - 4, area.bottom.toInt() - 4)
            } finally { bitmap.recycle(); hardware.recycle() }
        }
    }

    @Test fun tapWipeRunsInDrawWithoutRecomposingAndUsesOnlyOneFrozenFrame() {
        var reads = 0
        var compositions = 0
        var liveColor by mutableStateOf(Color.Red)
        var draws = 0
        var commits = 0
        lateinit var reveal: ThemeReveal
        compose.setContent {
            composeSurface = LocalView.current
            val graphics = LocalGraphicsContext.current
            val scope = rememberCoroutineScope()
            reveal = remember {
                ThemeReveal(graphics, scope, canRecord = { true }) { layer ->
                    reads++
                    Bitmap.createBitmap(layer.size.width, layer.size.height, Bitmap.Config.ARGB_8888)
                        .apply { eraseColor(android.graphics.Color.RED) }.asImageBitmap()
                }
            }
            CompositionLocalProvider(LocalThemeReveal provides reveal) {
                val origin = rememberThemeOrigin()
                SideEffect { compositions++ }
                Box(Modifier.size(280.dp, 500.dp).testTag("surface")
                    .drawBehind { drawSignal.intValue }
                    .then(reveal.modifier).drawBehind { draws++; drawRect(liveColor) }) {
                    Box(Modifier.offset(12.dp, 16.dp).size(40.dp).testTag("swatch")
                        .then(origin.modifier).clickable { origin.change { commits++; liveColor = Color.Blue } })
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        fun pump() {
            compose.mainClock.advanceTimeBy(32)
            pixelPair()
            compose.mainClock.advanceTimeBy(128)
        }
        compose.onNodeWithTag("swatch").performTouchInput { click() }
        pump()
        compose.runOnIdle { assertTrue("Reveal finished before midpoint", reveal.active) }
        val outward = pixelPair()
        assertEquals(1, reads)
        assertEquals(1, commits)
        assertTrue("Robolectric only rendered $draws frame(s)", draws >= 2)
        assertEquals(android.graphics.Color.BLUE, outward.first)
        assertEquals(android.graphics.Color.RED, outward.second)
        val before = compositions
        compose.mainClock.advanceTimeBy(560)
        assertEquals(android.graphics.Color.BLUE, pixelPair().second)
        assertFalse(reveal.active)
        assertEquals(before, compositions)
        compose.runOnIdle { reveal.change(Offset(32f, 36f), contract = true) { commits++ } }
        pump()
        compose.runOnIdle { assertTrue("Reveal finished before midpoint", reveal.active) }
        val inward = pixelPair()
        assertEquals(2, reads)
        assertEquals(2, commits)
        assertEquals(android.graphics.Color.RED, inward.first)
        assertEquals(android.graphics.Color.BLUE, inward.second)
        compose.runOnIdle { reveal.interrupt() }
        compose.mainClock.advanceTimeBy(32)
        assertEquals(android.graphics.Color.BLUE, pixelPair().first)
        assertFalse(reveal.active)
    }

    @Test fun softwarePreviewCommitsOnceWithoutRecordingOrDrawingRenderNodes() {
        var reads = 0
        var commits = 0
        lateinit var controller: ThemeReveal
        compose.setContent {
            val context = LocalGraphicsContext.current
            val scope = rememberCoroutineScope()
            controller = remember {
                ThemeReveal(context, scope, canRecord = { true }) {
                    reads++
                    error("Unexpected capture on a software canvas")
                }
            }
            Box(Modifier.fillMaxSize().then(controller.modifier).background(Color.Blue))
        }
        compose.runOnIdle {
            val view = compose.activity.findViewById<android.view.View>(android.R.id.content)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                controller.change(Offset(32f, 36f), contract = false) { commits++ }
                Snapshot.sendApplyNotifications()
                view.draw(android.graphics.Canvas(bitmap))
                assertEquals(android.graphics.Color.BLUE, bitmap.getPixel(40, 40))
            } finally { bitmap.recycle() }
        }
        compose.waitForIdle()
        assertEquals(1, commits)
        assertEquals(0, reads)
        assertFalse(controller.active)
    }

    @Test fun supersededAndInterruptedChoicesCommitInOrderOnlyOnce() {
        val commits = mutableListOf<Int>()
        lateinit var controller: ThemeReveal
        compose.setContent {
            val context = LocalGraphicsContext.current
            val scope = rememberCoroutineScope()
            controller = remember { ThemeReveal(context, scope, canRecord = { true }) }
            Box(Modifier.fillMaxSize().then(controller.modifier))
        }
        compose.runOnIdle {
            controller.change(Offset.Zero, false) { commits.add(1) }
            controller.change(Offset.Zero, true) { commits.add(2) }
            controller.interrupt()
            controller.interrupt()
        }
        compose.waitForIdle()
        assertEquals(listOf(1, 2), commits)
        assertFalse(controller.active)
    }

    @Test @Config(sdk = [24, 35])
    fun protectedAndReducedMotionSwitchesNeverSnapshot() {
        var protected by mutableStateOf(true)
        lateinit var controller: ThemeReveal
        var writes = 0
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides !protected) {
                controller = rememberThemeReveal(protected)
                Box(Modifier.fillMaxSize().then(controller.modifier))
            }
        }
        repeat(2) {
            compose.runOnIdle {
                controller.change(Offset.Zero, false) { writes++ }
                assertFalse(controller.active)
                protected = false
            }
        }
        assertEquals(2, writes)
    }

    @Test fun secondaryPageFollowsNavHostShrinksAndCancelsToIdenticalBounds() {
        lateinit var host: NavHostController
        lateinit var dispatcher: OnBackPressedDispatcher
        compose.setContent {
            dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            host = rememberNavController()
            NavHost(host, startDestination = "home",
                enterTransition = { paperPageEnter(false) }, exitTransition = { paperPageExit(false) },
                popEnterTransition = { paperPagePopEnter(false) }, popExitTransition = { paperPagePopExit(false) }) {
                composable("home") { Box(Modifier.fillMaxSize().testTag("home")) }
                paperComposable("theme_palette", host, revealContent = true) {
                    Box(Modifier.fillMaxSize().testTag("palette"))
                }
            }
        }
        compose.runOnIdle { host.navigate("theme_palette") }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val tag = compose.onNodeWithTag("palette")
        val before = tag.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 80f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(120f, 80f, .28f, BackEventCompat.EDGE_LEFT))
        }
        compose.mainClock.advanceTimeBy(80)
        val during = tag.fetchSemanticsNode().boundsInRoot
        assertTrue("Expected a visible card, not translation alone: $during / $before",
            during.left > 0f && during.height < before.height - 2f)
        compose.onNodeWithTag("home").assertExists()
        compose.runOnIdle { dispatcher.dispatchOnBackCancelled(); Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(850)
        assertEquals(before, tag.fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle { assertEquals("theme_palette", host.currentDestination?.route) }
    }

    @Test fun sheetRevokesAtStartNotAfterExitAndDoesNotDoubleDismiss() {
        val events = mutableListOf<String>()
        var open by mutableStateOf(true)
        compose.setContent {
            MyApplicationTheme {
                WenkuSheetHost(visible = open, anchorBounds = null,
                    onDismiss = { events += "unmounted"; open = false },
                    onDismissStarted = { events += "revoke" }) {
                    Text("Close", Modifier.clickable(onClick = paperDismiss {}))
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Close").performClick()
        compose.runOnIdle { assertEquals(listOf("revoke"), events) }
        compose.mainClock.advanceTimeBy(900)
        compose.onNodeWithText("Close").assertDoesNotExist()
        assertEquals(listOf("revoke", "unmounted"), events)
    }

    @Test @Config(sdk = [24, 35])
    fun welcomeSwipesRespectBoundariesCancelAndDoNotFinishImplicitly() {
        var finishes = 0
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides (android.os.Build.VERSION.SDK_INT < 30)) {
                    OnboardingScreen { finishes++ }
                }
            }
        }
        val area = compose.onNodeWithTag("onboarding_content_container")
        fun step(index: Int) {
            compose.waitForIdle()
            compose.onNodeWithTag("onboarding_description_$index", useUnmergedTree = true).assertIsDisplayed()
        }
        area.performTouchInput { swipeRight() }
        step(0)
        area.performTouchInput { down(centerRight); moveTo(center); cancel() }
        step(0)
        repeat(3) { index ->
            area.performTouchInput { swipeLeft() }
            step(index + 1)
        }
        area.performTouchInput { swipeLeft() }
        step(3)
        assertEquals(0, finishes)
        area.performTouchInput { swipeRight() }
        step(2)
        compose.onNodeWithTag("onboarding_action_button").assertIsDisplayed().performTouchInput { click() }
        step(3)
        compose.onNodeWithTag("onboarding_action_button").assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, finishes) }
    }

    @Test fun previewCardKeepsItsNodeWhileUpdatingTheActualSlider() {
        var card by mutableStateOf(CardTweaks())
        compose.setContent {
            MyApplicationTheme {
                CardAppearanceScreen(card, { update -> card = update(card) }, onBack = {})
            }
        }
        val preview = compose.onNodeWithText("实时预览", useUnmergedTree = true)
        val node = preview.assertIsDisplayed().fetchSemanticsNode().id
        val slider = compose.onNodeWithContentDescription("卡片圆角")
        slider.performScrollTo()
        for (step in listOf(.2f, .45f, .75f, .9f)) {
            slider.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(step) }
            compose.waitForIdle()
            assertEquals(2f + 46f * step, card.cornerRadiusDp, .5f)
            assertEquals(node, preview.fetchSemanticsNode().id)
        }
    }

    @Test @Config(sdk = [24, 35])
    fun scrolledCatalogueKeepsTitleReadableAndBackDoesNotActivateTheList() {
        val chapters = (1..60).map { com.example.source.ComicChapter(
            "c$it", "第 $it 话", order = it.toFloat()
        ) }
        var leaves = 0
        var opens = 0
        compose.setContent {
            MyApplicationTheme {
                ComicChaptersScreen(
                    book = com.example.source.SearchBook("book", "source", "几何目录", "作者"),
                    chapters = chapters,
                    loading = false, error = null, downloadingChapters = emptySet(),
                    downloadProgress = emptyMap(), pausedChapters = emptySet(),
                    onBack = { leaves++ }, onRetry = {}, onChapterClick = { opens++ },
                    onDownloadChapter = {}, onDownloadAll = {}, onPauseDownload = {},
                    onResumeDownload = {}, onCancelDownload = {},
                )
            }
        }
        compose.onNodeWithText("漫画详情").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(24)
        compose.waitForIdle()
        val title = compose.onNodeWithText("几何目录").assertIsDisplayed()
        title.performTouchInput { click() }
        compose.onNodeWithContentDescription("返回").performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(0, opens)
            assertEquals(1, leaves)
        }
    }

    @Test @Config(sdk = [24, 35])
    fun catalogGlassUsesOnlyTheTopStripAndObeysVisualPreferences() {
        var scrolled by mutableStateOf(false)
        var reduce by mutableStateOf(false)
        var contrast by mutableStateOf(false)
        var quality by mutableStateOf(RenderQuality.HIGH)
        var layer: com.kashif_e.backdrop.backdrops.LayerBackdrop? = null
        var expected = false
        compose.setContent {
            CompositionLocalProvider(
                LocalRenderQuality provides quality, LocalReduceMotion provides reduce,
                com.example.ui.wenku.LocalWenkuHighContrast provides contrast,
            ) {
                val strip = rememberCatalogStrip(scrolled)
                SideEffect {
                    expected = quality.realtimeGlass && !contrast && !reduce && scrolled &&
                        android.os.Build.VERSION.SDK_INT >= 33
                    layer = strip
                }
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.size(240.dp, 48.dp).catalogTopGlass(scrolled, strip))
                }
            }
        }
        compose.runOnIdle { assertNull(layer); scrolled = true }
        compose.runOnIdle {
            assertEquals(expected, layer != null)
            if (expected) {
                assertTrue(checkNotNull(layer).captureFromTop)
                assertTrue(checkNotNull(layer).captureStripHeightPx in 80..180)
            }
            reduce = true
        }
        compose.runOnIdle { assertNull(layer); reduce = false; contrast = true }
        compose.runOnIdle { assertNull(layer); contrast = false; quality = RenderQuality.LOW }
        compose.runOnIdle { assertNull(layer) }
    }
}
