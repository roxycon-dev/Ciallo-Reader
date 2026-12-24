package com.example.ui.comic

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.rules.TestRule
import androidx.compose.ui.unit.dp
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.reader.TouchAction
import com.example.ui.reader.TouchZone
import com.example.ui.wenku.LocalFoldPosture
import com.example.ui.wenku.FoldPosture
import com.example.ui.wenku.FoldPose
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w1280dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComicTabletReaderTest {
    private lateinit var compose: AndroidComposeTestRule<ActivityScenarioRule<ComicReaderTestActivity>, ComicReaderTestActivity>

    @OptIn(ExperimentalTestApi::class)
    @get:Rule
    val readerFixture = TestRule { base, description ->
        compose = if (description.methodName == "physicalSideGuttersScrollAndBottomCornerCanOpenHud") {
            // Queue composition effects on the test scheduler instead of resuming them
            // inline from the reader's IO worker. The loader itself still runs on real IO.
            createAndroidComposeRule<ComicReaderTestActivity>(effectContext = StandardTestDispatcher())
        } else {
            createAndroidComposeRule<ComicReaderTestActivity>()
        }
        compose.apply(base, description)
    }

    @Test fun smartSpreadResolvesWithoutChangingPersistedSettings() {
        val original = ComicReaderConfig(mode = ComicMode.SMART, automaticFit = true, doubleFirstAlone = true, doubleGapDp = 0f)
        assertEquals(ComicMode.SINGLE, original.forViewport(false, true).mode)
        assertEquals(ComicFit.FIT_WIDTH, original.forViewport(false, true).fit)
        val landscape = original.forViewport(true, true)
        assertEquals(ComicMode.DOUBLE, landscape.mode)
        assertEquals(ComicFit.FIT_PAGE, landscape.fit)
        assertTrue(landscape.doubleFirstAlone)
        assertEquals(0f, landscape.doubleGapDp, 0f)
        val reread = ComicReaderConfig.fromJson(original.toJson())
        assertEquals(ComicMode.SMART, reread.mode)
        assertTrue(reread.automaticFit)
        val configured = original.copy(automaticFit = false, fit = ComicFit.ORIGINAL)
        assertEquals(ComicFit.ORIGINAL, configured.forViewport(true, true).fit)
        assertEquals(ComicMode.SINGLE, original.copy(direction = ComicDirection.TTB).forViewport(true, true).mode)
        assertFalse(ComicReaderConfig.fromJson(JSONObject("""{"fit":"FIT_WIDTH"}""")).automaticFit)
    }

    @Test fun thumbZonesRespectReadingDirectionAndExplicitZones() {
        val size = Size(1280f, 800f)
        for (direction in listOf(ComicDirection.LTR, ComicDirection.RTL)) {
            val user = ComicReaderConfig(direction = direction)
            val effective = user.forViewport(true, true)
            val rtl = direction == ComicDirection.RTL
            assertEquals(if (rtl) ComicGestureAction.NEXT else ComicGestureAction.PREV,
                resolveTapAction(Offset(25f, 350f), size, effective))
            assertEquals(if (rtl) ComicGestureAction.PREV else ComicGestureAction.NEXT,
                resolveTapAction(Offset(1255f, 350f), size, effective))
            assertEquals(ComicGestureAction.TOGGLE_CONTROLS, resolveTapAction(Offset(25f, 770f), size, effective))
            assertEquals(ComicGestureAction.TOGGLE_CONTROLS, resolveTapAction(Offset(1255f, 770f), size, effective))
            assertFalse(effective.gesturePinchClose)
            assertFalse(effective.gestureEdgeSwipe)
            assertTrue(user.forViewport(false, false).gestureEdgeSwipe)
            assertTrue(user.forViewport(false, false).gesturePinchClose)
            assertTrue(user.copy(tabletGrip = false).forViewport(true, true).gesturePinchClose)
            val custom = TouchZone(id = "user", tap = TouchAction.CONTENTS)
            assertEquals(listOf(custom), user.withTouchZones(listOf(custom)).forViewport(true, true).touchZones)
        }
    }

    @Test fun widthAndPairedInspectorFitTheirPhysicalViewport() {
        assertEquals(588.8f, comicStripWidth(1024.dp, 640.dp, true, 100).value, .01f)
        assertEquals(720.dp, comicStripWidth(1280.dp, 800.dp, true, 100))
        assertEquals(800.dp, comicStripWidth(800.dp, 1280.dp, false, 100))
        assertEquals(360.dp, comicStripWidth(360.dp, 800.dp, false, 100))
        assertEquals(460.dp, comicPanelRailWidth(1280.dp, 460.dp, null))
        assertEquals(338.dp, comicPanelRailWidth(900.dp, 460.dp, 338.dp))
        assertEquals(0.dp to 510.dp, comicStripPadding(1000.dp, 720.dp, 490.dp to 510.dp, false))
        assertEquals(510.dp to 0.dp, comicStripPadding(1000.dp, 720.dp, 490.dp to 510.dp, true))
        assertEquals(540.dp to 40.dp, comicStripPadding(1000.dp, 420.dp, 490.dp to 500.dp, false))
    }

    @Test fun correctionSurvivesAStoreReopenButStaysScopedToChapterAndCover() {
        ComicSettingsStore(compose.activity).savePairingAnchor("book:1", "ch", "first", true, 3)
        val store = ComicSettingsStore(compose.activity)
        assertEquals(3, store.loadPairingAnchor("book:1", "ch", "first", true) ?: -1)
        assertNull(store.loadPairingAnchor("book:1", "ch", "first", false))
        assertNull(store.loadPairingAnchor("book:1", "ch-alt", "first", true))
        assertNull(store.loadPairingAnchor("book:1", "ch", "first-alt", true))
        assertNull(store.loadPairingAnchor("book:2", "ch", "first", true))
    }

    @Test fun filmRebalancesToFiveFramesAtBothEndsAndMirrorsWithRtl() {
        val refs = List(10) { ComicPageRef.Local("fixture-$it", "/missing/$it") }
        val spreads = ComicPageLayout.build(refs, emptyMap(), ComicReaderConfig()).spreads
        fun pages(index: Int, reverse: Boolean): List<Int> {
            val window = comicFilmWindow(index, spreads.size, reverse, expanded = true, spreadAt = spreads::get)!!
            return (window.leading + window.center + window.trailing).map { it.rawIndex }
        }
        assertEquals((0..4).toList(), pages(0, false))
        assertEquals((3..7).toList(), pages(5, false))
        assertEquals((9 downTo 5).toList(), pages(9, true))
    }

    @Test fun tabletopUsesTheHingeAsTheDisplayConsoleBoundary() {
        val key = "tablet-tabletop-fixture"
        ComicSettingsStore(compose.activity).saveBookConfig(key, ComicReaderConfig(
            mode = ComicMode.CONTINUOUS, direction = ComicDirection.LTR, pageAnim = ComicPageAnim.NONE,
            hideSystemBars = false,
        ))
        val fixture = ComicPageRef.Local("tabletop-page", "/missing/no-network")
        compose.setContent {
            MaterialTheme {
                val posture = FoldPosture(FoldPose.Tabletop, Rect(0f, 382f, 1500f, 406f))
                CompositionLocalProvider(LocalFoldPosture provides posture, LocalReduceMotion provides true) {
                    ComicReaderCore(listOf(fixture), key, null, key, 0, modifier = Modifier.fillMaxSize(), onExit = {})
                }
            }
        }
        val screen = compose.onNodeWithTag("comic_vertical_canvas", useUnmergedTree = true)
        val controls = compose.onNodeWithTag("comic_tabletop_console", useUnmergedTree = true)
        compose.waitUntil(8_000) { compose.onAllNodesWithTag("comic_tabletop_console").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(controls.fetchSemanticsNode().boundsInRoot.top - screen.fetchSemanticsNode().boundsInRoot.bottom >= 22f)
    }

    @Test fun sidewaysInspectorsOpenFromTheirControlsAndDismissOutward() {
        val fixture = ComicPageRef.Local("tablet-panel-fixture", "/missing/no-network")
        val key = "tablet-panel-book"
        ComicSettingsStore(compose.activity).saveBookConfig(key, ComicReaderConfig(
            mode = ComicMode.SMART, direction = ComicDirection.LTR, pageAnim = ComicPageAnim.NONE,
            hideSystemBars = false, automaticFit = true, doubleFirstAlone = true, doubleGapDp = 0f,
        ))
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ComicReaderCore(listOf(fixture), key, null, key, 0,
                        modifier = Modifier.fillMaxSize().testTag("tablet-reader-entry"), onExit = {})
                }
            }
        }
        val dock = compose.onNodeWithTag("comic_bottom_dock", useUnmergedTree = true)
        compose.waitUntil(12_000) {
            compose.onAllNodesWithContentDescription("阅读进度").fetchSemanticsNodes().isNotEmpty()
        }
        val density = compose.density.density
        val root = compose.onNodeWithTag("tablet-reader-entry").fetchSemanticsNode().boundsInRoot
        val hud = dock.fetchSemanticsNode().boundsInRoot
        assertTrue(hud.width / density in 780f..821f)
        assertTrue(hud.height / density < 152f)
        fun verify(trigger: String, tag: String, left: Boolean) {
            compose.onNodeWithContentDescription(trigger).performClick()
            val inspector = compose.onNodeWithTag(tag, useUnmergedTree = true)
            inspector.assertIsDisplayed()
            val bounds = inspector.fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.width / density in 400f..461f)
            assertTrue(if (left) bounds.left < root.left + 48 * density else bounds.right > root.right - 48 * density)
            inspector.performTouchInput {
                swipe(
                    Offset(width / 2f, 24 * density),
                    Offset(if (left) 4 * density else width - 4 * density, 24 * density),
                    durationMillis = 220,
                )
            }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
            }
        }
        verify("目录", "comic_toc_inspector", true)
        verify("阅读设置", "comic_settings_inspector", false)
    }

    @Test fun physicalSideGuttersScrollAndBottomCornerCanOpenHud() {
        val key = "tablet-edge-fixture"
        val files = List(4) { index ->
            File(compose.activity.cacheDir, "$key-$index.png").also { file ->
                val bitmap = Bitmap.createBitmap(120, 330, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(if (index % 2 == 0) android.graphics.Color.BLUE else android.graphics.Color.RED)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
        val refs = files.mapIndexed { i, file -> ComicPageRef.Local("$key-$i", file.absolutePath) }
        ComicSettingsStore(compose.activity).saveBookConfig(key, ComicReaderConfig(
            mode = ComicMode.CONTINUOUS, direction = ComicDirection.LTR, pageAnim = ComicPageAnim.NONE,
            showThumbPreview = false, hideSystemBars = false,
        ))
        var latestRaw = -1
        var mounted by mutableStateOf(true)
        try {
            // Warm the independent native fixture before ComicReaderCore can launch
            // parallel size probes and IO loads. All actual page loads remain real.
            compose.runOnUiThread { warmNativeComicDecode(files.first(), 120, 330) }
            compose.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        if (mounted) {
                            ComicReaderCore(refs, key, null, key, 0, modifier = Modifier.fillMaxSize().testTag("tablet_comic_entry"),
                                onPageChanged = { raw, _ -> latestRaw = raw }, onExit = {})
                        }
                    }
                }
            }
            val canvas = compose.onNodeWithTag("comic_vertical_canvas", useUnmergedTree = true)
            // The untampered local PNG has to be rendered before measuring/touching
            // the gutter. A mounted canvas or a loading placeholder is not enough.
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription(com.example.i18n.pageOf("1")).fetchSemanticsNodes().isNotEmpty()
            }
            val art = compose.onNodeWithTag("comic_vertical_art_0", useUnmergedTree = true)
            val surface = canvas.fetchSemanticsNode().boundsInRoot
            val printed = art.fetchSemanticsNode().boundsInRoot
            assertTrue("Art must have a real blank gutter on both sides", printed.left - surface.left > 150f)
            assertTrue(surface.right - printed.right > 150f)
            // HUD is initially shown. Corner tap in the blank edge hides it and a second opens it.
            canvas.performTouchInput { click(Offset(24f, height * .79f)) }
            compose.waitUntil(6_000) { compose.onAllNodesWithContentDescription("阅读进度").fetchSemanticsNodes().isEmpty() }
            repeat(4) {
                canvas.performTouchInput {
                    swipe(Offset(24f, height * .78f), Offset(24f, height * .2f), durationMillis = 350)
                }
            }
            compose.waitUntil(8_000) { latestRaw > 0 }
            canvas.performTouchInput { advanceEventTime(450); click(Offset(width - 24f, height * .79f)) }
            compose.waitUntil(6_000) { compose.onAllNodesWithContentDescription("阅读进度").fetchSemanticsNodes().isNotEmpty() }
        } finally {
            try {
                // Dispose the reader (including its background loader) before
                // deleting the fixture images it may still be reading.
                compose.runOnUiThread { mounted = false }
                compose.waitForIdle()
            } finally {
                files.forEach { it.delete() }
            }
        }
    }
}
