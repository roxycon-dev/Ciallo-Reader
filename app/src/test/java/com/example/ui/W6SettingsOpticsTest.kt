package com.example.ui

import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.data.PreferencesManager
import com.example.source.network.NetworkSettings
import com.example.source.network.ProxyMode
import com.example.ui.components.CardTweaks
import com.example.ui.components.LocalCardTweaks
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.PageTurnSelectorRow
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.pageturn.PageTurnType
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class W6OpticsMathTest {
    @Test fun driveIsPeriodicBoundedAndSeparatesTiltFromContact() {
        for (control in CardControl.entries) {
            val cycle = (0L..6000L step 16L).map { cardPose(control, it) }
            assertEquals(cycle.first(), cycle.last())
            assertTrue(cycle.all { abs(it.x) <= 1f && abs(it.y) <= 1f && it.depth in 0f..1f })
            if (control == CardControl.Tilt || control == CardControl.Perspective) {
                assertTrue(cycle.all { it.depth == 0f })
                assertEquals(4, cycle.zipWithNext().count { (a, b) -> (a.x > 0) != (b.x > 0) })
                assertEquals(6, cycle.zipWithNext().count { (a, b) -> (a.y > 0) != (b.y > 0) })
            } else {
                assertTrue(cycle.all { it.x == 0f && it.y == 0f })
                assertTrue(cycle.maxOf { it.depth } - cycle.minOf { it.depth } > .70f)
            }
            assertEquals(CardPose(), cycle.first().blend(CardPose(), 1f))
        }
    }

    @Test fun networkSampleDoesNotImplyAWorkingProxyUntilItIsConfigured() {
        val pending = NetworkSettings(proxyMode = ProxyMode.HTTP, dohEnabled = true)
        assertEquals(NetworkLights(ProxyMode.HTTP, false, true), networkLights(pending))
        val configured = pending.copy(proxyHost = "example.invalid")
        assertEquals(NetworkLights(ProxyMode.HTTP, true, true), networkLights(configured))
        assertFalse(networkLights(configured.copy(proxyPort = 0)).configured)
        assertFalse(networkLights(configured.copy(proxyMode = ProxyMode.DIRECT)).configured)
        assertFalse(networkLights(configured.copy(proxyMode = ProxyMode.SYSTEM)).configured)
    }

    @Test fun cameraPlanesAndCancellationStaySafeForMultitouchAndWidePanes() {
        for (width in listOf(0f, 180f, 360f, 900f, 1600f)) {
            val near = previewCamera(width, 100f, 3f)
            assertTrue(near >= .18f * (width + 100f))
            assertTrue(near < previewCamera(width, 100f, 3.1f))
            assertTrue(previewCamera(width, 100f, 3.1f) < previewCamera(width, 100f, 12f))
        }
        val contact = CardPreviewContact()
        contact.drag(CardControl.Tilt, true)
        contact.drag(CardControl.Radius, true)
        contact.drag(CardControl.Tilt, false)
        assertEquals(CardControl.Radius, contact.active)
        contact.drag(CardControl.Radius, false)
        assertNull(contact.active)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w393dp-h873dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalRoborazziApi::class)
class W6SettingsOpticsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // Mirror MainActivity's root Surface: transparent glass relies on its paper
    // and default text color, which MaterialTheme alone does not provide.
    @Composable
    private fun ReaderSurface(
        darkTheme: Boolean = false,
        primary: Int = 2,
        accent: Int = 2,
        content: @Composable () -> Unit
    ) {
        MyApplicationTheme(darkTheme, primary, accent) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
        }
    }

    private fun assertDarkPaperInk(label: String) {
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("Unreadable dark paper text: $label", layouts.single().layoutInput.style.color.luminance() > .55f)
    }

    private fun frame(name: String, node: SemanticsNodeInteraction = compose.onRoot()): Int {
        val file = File("build/reports/w6-optics/$name.png")
        file.parentFile?.mkdirs()
        node.captureRoboImage(file.absolutePath, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val bitmap = requireNotNull(BitmapFactory.decodeFile(file.absolutePath))
        return try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue("Empty image: $name", pixels.any { it != pixels.first() })
            pixels.contentHashCode()
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun openingRestReminderFromGridPersistsTheSteppedTextNotTheOldTypedValue() {
        val prefs = PreferencesManager(compose.activity)
        prefs.restReminderMinutes = 17
        compose.setContent {
            ReaderSurface {
                SettingsTabScreen(prefs, emptyList())
            }
        }
        compose.onNodeWithTag("settings_content").performScrollToKey("settings-护眼与提醒")
        compose.onNodeWithTag("rest_minutes_open").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(1500)
        val input = compose.onNodeWithTag("minutes_input")
        fun typed() = input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        fun step(name: String) = compose.onNodeWithTag("minutes_$name").performClick()
        assertEquals("17", typed())
        step("plus")
        assertEquals("18", typed())
        input.performTextReplacement("180")
        step("plus")
        assertEquals("180", typed())
        input.performTextReplacement("1")
        step("minus")
        assertEquals("1", typed())
        input.performTextReplacement("63")
        step("minus")
        assertEquals("62", typed())
        frame("minutes", compose.onNode(isDialog()))
        compose.onNodeWithTag("minutes_confirm").performClick()
        compose.mainClock.advanceTimeBy(1500)
        input.assertDoesNotExist()
        compose.runOnIdle { assertEquals(62, prefs.restReminderMinutes) }
    }

    @Test fun selectedPageTurnReplaysWithoutRewritingTheChoiceAndObeysReducedMotion() {
        var writes = 0
        var reduced by mutableStateOf(false)
        compose.setContent {
            ReaderSurface {
                CompositionLocalProvider(LocalReduceMotion provides reduced) {
                    Column(Modifier.fillMaxWidth()) {
                        PageTurnSelectorRow("Slide", "", PageTurnType.SLIDE, selected = true, onClick = { writes++ },
                            modifier = Modifier.testTag("selected_slide"))
                    }
                }
            }
        }
        val row = compose.onNodeWithTag("selected_slide").assertIsSelected()
        val page = compose.onNodeWithTag("page_turn_demo_${PageTurnType.SLIDE.id}", useUnmergedTree = true)
        compose.mainClock.advanceTimeBy(1200)
        val end = frame("slide-end", page)
        compose.mainClock.autoAdvance = false
        row.performClick()
        compose.mainClock.advanceTimeBy(208)
        assertNotEquals(end, frame("slide-replay", page))
        compose.mainClock.advanceTimeBy(1100)
        assertEquals(end, frame("slide-done", page))
        compose.mainClock.autoAdvance = true
        compose.runOnIdle { reduced = true }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val static = frame("slide-static", page)
        assertNotEquals("Reduced motion should show a fixed mid-turn", end, static)
        row.performClick()
        compose.mainClock.advanceTimeBy(224)
        assertEquals(static, frame("slide-reduced", page))
        assertEquals(0, writes)
    }

    @Test fun cardTuningUsesTheRealFourDragEventsAndReturnsToRestWithoutReplacingTheCard() {
        var tweaks by mutableStateOf(CardTweaks())
        compose.setContent {
            ReaderSurface {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MAX) {
                    CardAppearanceScreen(tweaks, { update -> tweaks = update(tweaks) }, onBack = {})
                }
            }
        }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(2)
        val reset = compose.onNodeWithTag("card_tweaks_reset")
        reset.assertIsNotEnabled()
        val preview = compose.onNodeWithTag("card_live_preview", useUnmergedTree = true)
        val id = preview.fetchSemanticsNode().id
        listOf("3D 倾斜最大角度", "立体透视强度（越大越立体）", "压力形变强度", "压力形变半径")
            .forEachIndexed { i, label ->
                val slider = compose.onNodeWithContentDescription(label)
                slider.performScrollTo()
                compose.waitForIdle()
                val before = tweaks
                compose.mainClock.autoAdvance = false
                slider.performTouchInput { down(center); moveBy(Offset(width * .17f, 0f), 70) }
                compose.mainClock.advanceTimeBy(320)
                val held = frame("card-$i-held", preview)
                assertNotEquals(label, before, tweaks)
                compose.mainClock.advanceTimeBy(752)
                val moved = frame("card-$i-moved", preview)
                assertNotEquals("Synthetic drive must continue with a stationary thumb: $label", held, moved)
                slider.performTouchInput { if (i % 2 == 0) up() else cancel() }
                compose.mainClock.advanceTimeBy(1300)
                val settled = frame("card-$i-rest", preview)
                compose.mainClock.advanceTimeBy(320)
                assertEquals(settled, frame("card-$i-still", preview))
                compose.mainClock.autoAdvance = true
                assertEquals(id, preview.fetchSemanticsNode().id)
            }
        list.performScrollToIndex(2)
        reset.assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(CardTweaks(), tweaks) }
        reset.assertIsNotEnabled()
        frame("card-controls")
    }

    @Test fun dashboardTracksAppearanceAndRevealsTheActualFilter() {
        val prefs = PreferencesManager(compose.activity)
        var card by mutableStateOf(CardTweaks())
        var filter by mutableStateOf(false)
        compose.setContent {
            ReaderSurface(darkTheme = true) {
                CompositionLocalProvider(LocalCardTweaks provides card) {
                    SettingsTabScreen(prefs, emptyList(), onOpenThemePalette = {}, onOpenCardTweaks = {},
                        onOpenNetworkToolbox = {}, blueLightFilterVal = filter, onBlueLightFilterChange = { filter = it })
                }
            }
        }
        val grid = compose.onNodeWithTag("settings_content")
        compose.onNodeWithTag("settings_palette_sample", true).assertIsDisplayed()
        val chip = compose.onNodeWithTag("settings_card_sample", true)
        chip.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "R16 · α1.00"))
        compose.runOnIdle { card = card.copy(cornerRadiusDp = 24f, cardAlpha = .65f) }
        chip.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "R24 · α0.65"))
        frame("dashboard-dark")
        assertDarkPaperInk("主题配色方案")
        fun headerHeight() = compose.onNodeWithTag("settings_header", true)
            .getUnclippedBoundsInRoot().let { (it.bottom - it.top).value }
        val expanded = headerHeight()
        fun scrollStep(): Float {
            grid.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, 12f) }
            compose.waitForIdle()
            return headerHeight()
        }
        val first = scrollStep()
        val second = scrollStep()
        assertTrue("Expected continuous header: $expanded, $first, $second",
            expanded > first && first > second && second > 0f)
        grid.performScrollToKey("settings-护眼与提醒")
        val toggle = compose.onNodeWithTag("settings_filter_toggle").performScrollTo()
        toggle.performTouchInput { click() }
        compose.onNodeWithText("当前强度").assertIsDisplayed()
        frame("dashboard-filter")
        toggle.performTouchInput { click() }
        compose.onNodeWithText("当前强度").assertDoesNotExist()
        grid.performScrollToKey("settings-网络工具箱")
        compose.onNodeWithTag("settings_network_sample", true).assertIsDisplayed()
        frame("dashboard-links")
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h702dp-mdpi")
    fun englishPreviewControlsRemainReachableAtLargeTypeAndReducedMotion() {
        val previous = com.example.i18n.AppLocale.language
        var card by mutableStateOf(CardTweaks())
        var openPalette by mutableStateOf(false)
        var primary by mutableIntStateOf(1)
        try {
            com.example.i18n.AppLocale.language = com.example.i18n.AppLanguage.EN
            compose.setContent {
                ReaderSurface(darkTheme = true, primary = primary) {
                    CompositionLocalProvider(
                        LocalReduceMotion provides true,
                        com.example.i18n.LocalStrings provides com.example.i18n.StringTable(com.example.i18n.AppLanguage.EN),
                        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1f, 1.5f)
                    ) {
                        if (openPalette) {
                            ThemePaletteScreen(primary, 2, { primary = it }, {}, {})
                        } else {
                            CardAppearanceScreen(card, { transform -> card = transform(card) }, {})
                        }
                    }
                }
            }
            compose.onNodeWithText("Live preview", useUnmergedTree = true).assertIsDisplayed()
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToIndex(1)
            compose.onNodeWithContentDescription("Press deformation radius").performScrollTo().assertIsDisplayed()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(.8f) }
            compose.runOnIdle { assertEquals(2.1f, card.pressRadius, .001f) }
            list.performScrollToIndex(2)
            frame("card-en-320dp-150")
            assertDarkPaperInk("Live preview")
            compose.onNodeWithTag("card_tweaks_reset").assertIsDisplayed().performClick()
            compose.runOnIdle {
                assertEquals(CardTweaks(), card)
                openPalette = true
            }
            compose.onNodeWithContentDescription("Primary colour · Orange").performScrollTo()
                .performClick().assertIsSelected()
            frame("palette-en-320dp-150")
            for (label in listOf("Purple", "Orange")) {
                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                compose.onAllNodesWithText(label, useUnmergedTree = true)[0]
                    .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                assertTrue("$label must fit one line: ${layout.size} lines=${layout.lineCount} " +
                    "wide=${layout.didOverflowWidth} tall=${layout.didOverflowHeight}",
                    layout.lineCount == 1 && !layout.hasVisualOverflow)
            }
        } finally {
            compose.runOnUiThread { com.example.i18n.AppLocale.language = previous }
        }
    }

    // 304dp minus two 24dp insets leaves 256dp, below the 268dp one-line threshold.
    @Test @Config(qualifiers = "zh-rCN-w304dp-h960dp-mdpi")
    fun paletteTracksARealWrappedSelectionAndBothLiveSwatches() {
        var primary by mutableIntStateOf(0)
        var accent by mutableIntStateOf(1)
        compose.setContent {
            ReaderSurface(false, primary, accent) {
                ThemePaletteScreen(primary, accent, { primary = it }, { accent = it }, {})
            }
        }
        val first = compose.onNodeWithContentDescription("主色调 · 蓝").assertIsSelected()
        val last = compose.onNodeWithContentDescription("主色调 · 橙")
        assertTrue(last.fetchSemanticsNode().boundsInRoot.top > first.fetchSemanticsNode().boundsInRoot.top)
        frame("palette-start")
        compose.mainClock.autoAdvance = false
        last.performClick()
        compose.mainClock.advanceTimeBy(96)
        val moving = frame("palette-flight")
        compose.mainClock.advanceTimeBy(1100)
        assertNotEquals(moving, frame("palette-end"))
        compose.mainClock.autoAdvance = true
        last.assertIsSelected()
        compose.onNodeWithContentDescription("强调色 · 粉").performClick().assertIsSelected()
        compose.onNodeWithTag("theme_palette_preview_0").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "#AB410B"))
        compose.onNodeWithTag("theme_palette_preview_1").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "#AC316B"))
        assertEquals(4, primary)
        assertEquals(3, accent)
    }
}
