package com.example.ui.reader

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesManager
import com.example.ui.pageturn.PageTurnContainer
import com.example.ui.pageturn.PageTurnType
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.pageturn.PageCurlReaderContainer
import com.example.ui.pageturn.scrubberWindow
import com.example.ui.comic.comicSwipeBelongsToSystem
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rUS-w360dp-h780dp")
class ReaderHoldTest {
    @get:Rule val compose = createComposeRule()

    @Test fun oneLongPressCannotBothSelectAndOpenAScrubberEvenWithACachedCallback() {
        val hold = ReaderHold()
        var selected = 0
        var menu = 0
        var page = 0
        var scrub = 0
        var pulses = 0
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { pulses++ }
        }
        var layout: TextLayoutResult? = null
        val word = "Selection"
        compose.setContent {
            CompositionLocalProvider(LocalReaderHold provides hold, LocalHapticFeedback provides haptics) {
                PageCurlReaderContainer(
                    currentContent = {
                        BasicText(word, style = TextStyle(fontSize = 22.sp),
                            modifier = Modifier.testTag("text")
                                .readerTextLongPress(word, 0, { layout }) { selected++ },
                            onTextLayout = { layout = it })
                    },
                    nextContent = {}, prevContent = {},
                    onNextPage = { page++ }, onPrevPage = { page++ },
                    onClickCenter = { menu++ }, onLongPressCenter = { scrub++ },
                    menuVisible = false
                )
            }
        }
        val target = compose.onNodeWithTag("text")
        target.assertIsDisplayed()
        val point = compose.runOnIdle { requireNotNull(layout).getBoundingBox(3).center }
        target.performTouchInput { down(point) }
        compose.mainClock.advanceTimeBy(1500L)
        target.performTouchInput { advanceEventTime(1500L); up() }
        compose.waitForIdle()
        assertEquals(1, selected)
        assertEquals(0, scrub)
        assertEquals(0, menu)
        assertEquals(0, page)
        assertEquals(0, pulses)
    }

    private fun exerciseHold(
        enabled: Boolean = true,
        delay: Int = 1500,
        curl: Boolean = false,
        zones: Boolean = false,
        blank: Boolean = false,
        minimal: Boolean = false,
        centered: Boolean = false,
        duration: Long,
        selectCount: Int = 0,
        previewCount: Int = 0,
        tapCount: Int = 0,
        multiTouch: Boolean = false,
    ) {
        val hold = ReaderHold(enabled, delay)
        var selected = 0
        var previews = 0
        var taps = 0
        val binding = ReaderTouchBinding(
            zones = if (zones) listOf(TouchZone(left = 0f, top = 0f, right = 1f, bottom = 1f)) else null,
            onAction = { taps++ }
        )
        var layout: TextLayoutResult? = null
        val word = "Selection text"
        val content: @Composable () -> Unit = {
            BasicText(word, style = TextStyle(fontSize = 20.sp, textAlign = if (centered) TextAlign.Center else TextAlign.Start),
                modifier = Modifier.fillMaxWidth().testTag("paragraph")
                    .readerTextLongPress(word, 25, { layout }) {
                        assertEquals(25, it.sourceOffset)
                        selected++
                    },
                onTextLayout = { layout = it })
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalReaderHold provides hold,
                LocalRenderQuality provides if (minimal) RenderQuality.MINIMAL else RenderQuality.HIGH,
            ) {
                if (curl) PageCurlReaderContainer(
                    touchBinding = binding, currentContent = content, nextContent = {}, prevContent = {},
                    onPrevPage = { taps++ }, onNextPage = { taps++ }, onClickCenter = { taps++ },
                    onLongPressCenter = { previews++ }, menuVisible = false
                ) else PageTurnContainer(
                    pageTurnMode = PageTurnType.SLIDE.id, touchBinding = binding,
                    currentContent = content, nextContent = {}, prevContent = {},
                    onPrevPage = { taps++ }, onNextPage = { taps++ }, onClickLeft = { taps++ },
                    onClickRight = { taps++ }, onClickCenter = { taps++ }, onLongPressCenter = { previews++ }
                )
            }
        }
        val target = compose.onNodeWithTag("paragraph").assertIsDisplayed()
        val point = compose.runOnIdle {
            val textLayout = requireNotNull(layout)
            val glyph = textLayout.getBoundingBox(3).center
            val space = Offset(textLayout.size.width - 4f, glyph.y)
            if (centered) assertTrue(glyph.x in (textLayout.size.width / 3f)..(textLayout.size.width * 2f / 3f))
            assertNotNull(readerGlyphAt(word, textLayout, glyph))
            assertNull(readerGlyphAt(word, textLayout, space))
            assertNull(readerGlyphAt(word, textLayout, textLayout.getBoundingBox(9).center))
            if (blank) space else glyph
        }
        target.performTouchInput {
            down(0, point)
            if (multiTouch) down(1, point + Offset(30f, 0f))
            // The Android event dispatcher also advances the main clock between input events.
            // Advancing both clocks manually would turn a 1.2 s release into a 2.4 s press.
            advanceEventTime(duration)
            if (multiTouch) up(1)
            up(0)
        }
        compose.waitForIdle()
        assertEquals("selection count", selectCount, selected)
        assertEquals("page preview count", previewCount, previews)
        assertEquals("unintended tap, chapter or page action", tapCount, taps)
    }

    @Test fun delayCanExceedThePagePreviewDeadline() =
        exerciseHold(duration = 1750, selectCount = 1)

    @Test fun curlAlsoWaitsForTheConfiguredDelay() =
        exerciseHold(curl = true, duration = 1750, selectCount = 1)

    @Test fun releasingDuringALongConfiguredDelayDoesNotPreviewOrTurn() =
        exerciseHold(duration = 1200)

    @Test fun curlEarlyReleaseDoesNotPreviewOrTurn() =
        exerciseHold(curl = true, duration = 1200)

    @Test fun curlEarlyReleaseInTheMiddleDoesNotOpenChrome() =
        exerciseHold(curl = true, centered = true, duration = 1200)

    @Test fun minimalModeKeepsThePreviewWhenSelectionIsOff() =
        exerciseHold(minimal = true, enabled = false, duration = 1200, previewCount = 1)

    @Test fun minimalModeKeepsTheOriginalTap() =
        exerciseHold(minimal = true, duration = 80, tapCount = 1)

    @Test fun minimalModeRespectsTextPriority() =
        exerciseHold(minimal = true, duration = 1750, selectCount = 1)

    @Test fun minimalModeNeverTurnsOnAnEarlyRelease() =
        exerciseHold(minimal = true, duration = 1200)

    @Test fun disablingSelectionRestoresThePagePreviewOverText() =
        exerciseHold(enabled = false, duration = 1250, previewCount = 1)

    @Test fun blankAreaStillPreviewsAtItsNormalDeadline() =
        exerciseHold(blank = true, duration = 1250, previewCount = 1)

    @Test fun aShortSelectionDelayNeverAlsoOpensThePreview() =
        exerciseHold(delay = 250, duration = 1300, selectCount = 1)

    @Test fun aShortTapStillReachesThePageController() =
        exerciseHold(duration = 80, tapCount = 1)

    @Test fun customZonesDoNotStealReservedSelections() =
        exerciseHold(zones = true, duration = 1700, selectCount = 1)

    @Test fun customZonesRestoreThePagePreviewWhenSelectionIsOff() =
        exerciseHold(zones = true, enabled = false, duration = 1200, previewCount = 1)

    @Test fun addingASecondFingerCancelsBothHolds() =
        exerciseHold(multiTouch = true, duration = 1650)

    @Test fun selectionControlsPersistAndDoNotResetTheDurationWhenDisabled() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = PreferencesManager(context)
        val oldEnabled = prefs.readerSelectionEnabled
        val oldDelay = prefs.readerSelectionHoldMs
        val oldLanguage = AppLocale.language
        try {
            AppLocale.language = AppLanguage.EN
            prefs.readerSelectionEnabled = true
            prefs.readerSelectionHoldMs = 0
            compose.setContent { ReaderSelectionControls(prefs) }
            val enabledText = context.getString(com.example.R.string.reader_select_enabled)
            val durationText = context.getString(com.example.R.string.reader_select_duration)
            val resetText = context.getString(com.example.R.string.reader_select_system)
            compose.onNodeWithText(enabledText).assertIsOn()
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(1650f) }
            compose.waitForIdle()
            assertEquals(1650, PreferencesManager(context).readerSelectionHoldMs)
            compose.onNodeWithText(enabledText).performClick()
            compose.onNodeWithText(durationText).assertDoesNotExist()
            assertFalse(PreferencesManager(context).readerSelectionEnabled)
            compose.onNodeWithText(enabledText).performClick()
            compose.onNodeWithText(durationText).assertIsDisplayed()
            assertEquals(1650, PreferencesManager(context).readerSelectionHoldMs)
            compose.onNodeWithText(resetText).performClick()
            compose.waitForIdle()
            assertEquals(0, PreferencesManager(context).readerSelectionHoldMs)
            assertTrue(PreferencesManager(context).readerSelectionEnabled)
        } finally {
            prefs.readerSelectionEnabled = oldEnabled
            prefs.readerSelectionHoldMs = oldDelay
            AppLocale.language = oldLanguage
        }
    }

    @Test fun longPressAccessibilityAndPointerReuse() {
        assertEquals(1000L, scrubHoldMillis(500))
        assertTrue(scrubHoldMillis(1500) > 1500L)
        val hold = ReaderHold()
        assertTrue(hold.claim(2, 7))
        assertFalse(hold.claim(2, 7))
        assertTrue(hold.claim(2, 8))
    }

    @Test fun scrubWindowGrowsAndShrinksWithProgressiveLayout() {
        assertEquals(listOf(1, 0), scrubberWindow(0, null, 2))
        assertEquals((0..6).toSet(), scrubberWindow(0, null, 25).toSet())
        assertEquals(13, scrubberWindow(400_000, null, 1_000_000).size)
        assertEquals(9, scrubberWindow(8, 9, 10).last())
        assertEquals(listOf(0, 1), scrubberWindow(8, 9, 2))
        assertTrue(scrubberWindow(0, null, 0).isEmpty())
    }

    @Test fun reserveOnlyTheCorrectOuterEdgesWhenNoAdjacentChapterExists() {
        for (rtl in listOf(false, true)) {
            val prevEdge = if (rtl) 359f else 1f
            val nextEdge = 360f - prevEdge
            val delta = if (rtl) -30f else 30f
            fun yields(x: Float, dx: Float, page: Int, previous: Boolean = false, next: Boolean = false) =
                comicSwipeBelongsToSystem(x, 360f, 24f, dx, rtl, page, 10, previous, next)
            assertTrue(yields(prevEdge, delta, 0))
            assertTrue(yields(nextEdge, -delta, 9))
            assertFalse(yields(prevEdge, delta, 0, previous = true))
            assertFalse(yields(nextEdge, -delta, 9, next = true))
            assertFalse(yields(180f, delta, 0))
            assertFalse(yields(prevEdge, delta, 1))
            assertFalse(yields(nextEdge, -delta, 8))
        }
    }
}
