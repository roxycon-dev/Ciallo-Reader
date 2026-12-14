package com.example.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.PreferencesManager
import com.example.ui.components.MascotEmptyState
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.mascot.MascotSpriteSheet
import com.example.ui.theme.AppFonts
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.Typography
import com.example.ui.wenku.wenkuColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h640dp-320dpi")
class PaperEditorialTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun lightPlateHasOneMarkAndCanSkip() = checkPlate(dark = false)
    @Test fun darkPlateHasOneMarkAndCanSkip() = checkPlate(dark = true)

    private fun checkPlate(dark: Boolean) {
        val prefs = PreferencesManager(compose.activity).apply {
            splashPureMode = false
            customSplashPosterUri = null
        }
        var done = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MyApplicationTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    SplashScreen(prefs) { done++ }
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.onAllNodesWithContentDescription("Ciallo Reader", useUnmergedTree = true)
            .assertCountEquals(1)
        compose.onNodeWithText("EX LIBRIS · CIALLO", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("splash_quote", useUnmergedTree = true).assertIsDisplayed()
        capture(if (dark) "plate-dark" else "plate-light", dark)
        compose.onNodeWithText("点击跳过").performClick()
        compose.mainClock.advanceTimeBy(1200)
        assertEquals(1, done)
    }

    @Test fun pureModeNavigatesWithoutDrawingAMarkOrReadingAPoster() {
        val prefs = PreferencesManager(compose.activity).apply {
            splashPureMode = true
            customSplashPosterUri = "file:///missing-not-a-poster.png"
        }
        var done = 0
        compose.setContent { MyApplicationTheme { SplashScreen(prefs) { done++ } } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Ciallo Reader", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("EX LIBRIS · CIALLO").assertDoesNotExist()
        assertEquals(1, done)
    }

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h720dp-320dpi")
    fun welcomeTextAt360dpDoesNotStrandAPunctuationTail() {
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalReduceMotion provides true) { OnboardingScreen {} }
            }
        }
        assertWelcomeLineBalance()
        capture("onboard-360")
    }

    private fun assertWelcomeLineBalance() {
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithTag("onboarding_description_0", useUnmergedTree = true)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {
                assertTrue(it(layouts))
            }
        val layout = layouts.single()
        val lines = (0 until layout.lineCount).map { line ->
            layout.layoutInput.text.text.substring(layout.getLineStart(line), layout.getLineEnd(line, true))
        }
        assertTrue("Unbalanced welcome lines: $lines", lines.size > 1 && lines.all { it.count(Char::isLetterOrDigit) >= 3 })
        assertTrue("Clipped welcome: $lines", !layout.hasVisualOverflow)
    }

    @Test fun onboardingKeepsItsActionAtLargeTextAndCompletesOnlyOnce() {
        var done = 0
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalReduceMotion provides true,
                    LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f),
                ) {
                    OnboardingScreen { done++ }
                }
            }
        }
        assertWelcomeLineBalance()
        repeat(4) { index ->
            compose.onNodeWithTag("onboarding_illustration_card_$index", useUnmergedTree = true)
                .assertIsDisplayed()
            val action = compose.onNodeWithTag("onboarding_action_button")
            action.assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(48.dp)
            if (index == 0 || index == 3) capture("onboard-$index")
            action.performClick()
        }
        compose.waitForIdle()
        assertEquals(1, done)
    }

    @Test fun emptyShelfAndStatsReadAsLiteraryTitlesAndKeepAnAction() {
        val dark = mutableStateOf(false)
        var clicks = 0
        compose.setContent {
            MyApplicationTheme(darkTheme = dark.value) {
                CompositionLocalProvider(
                    LocalReduceMotion provides true,
                    LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.45f),
                ) {
                    Box(Modifier.fillMaxSize().background(wenkuColors().paper), contentAlignment = Alignment.Center) {
                        MascotEmptyState(
                            MascotSpriteSheet.sadDrawable,
                            if (dark.value) "「暂无阅读统计记录」" else "「书架空空如也」",
                            "Roxy 已经备好了专属书签。",
                            actionLabel = "立即前往书架阅读",
                            onActionClick = { clicks++ },
                            testTagPrefix = "empty",
                        )
                    }
                }
            }
        }
        repeat(2) {
            val title = if (dark.value) "暂无阅读统计记录" else "书架空空如也"
            compose.onNodeWithTag("empty_title").assertTextEquals(title).assertIsDisplayed()
            compose.onNodeWithTag("empty_mascot_image", useUnmergedTree = true).assertIsDisplayed()
            val action = compose.onNodeWithTag("empty_action_button")
            action.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            capture(if (dark.value) "empty-dark" else "empty-light")
            action.performClick()
            compose.runOnIdle { dark.value = !dark.value }
        }
        assertEquals(2, clicks)
    }

    @Test fun archiveDigitsAndLiteraryLineBreaks() {
        assertEquals(AppFonts.Serif, Typography.displayMedium.fontFamily)
        assertEquals(AppFonts.Default, Typography.labelLarge.fontFamily)
        assertEquals("'tnum', 'lnum'", Typography.bodyMedium.fontFeatureSettings)
        val sentence = "人类的赞歌是勇气的赞歌，人类的伟大是勇气的伟大！"
        assertEquals("人类的赞歌是勇气的赞歌，\n人类的伟大是勇气的伟大！", splitPlateQuote(sentence))
        assertEquals("别着急。", splitPlateQuote("别着急。"))
    }

    private fun capture(name: String, dark: Boolean? = null) {
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val dir = File("build/outputs/crystal/editorial").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            if (dark != null) {
                val pixel = bitmap.getPixel(8, bitmap.height / 2)
                assertEquals("Paper at the left margin", dark, android.graphics.Color.red(pixel) < 100)
            }
            bitmap.recycle()
        }
    }
}
