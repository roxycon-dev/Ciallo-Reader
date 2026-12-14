package com.example.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.ui.comic.ReaderPolishProbeActivity
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-420dpi")
class ReaderGlassPolishTest {
    @get:Rule val compose = createAndroidComposeRule<ReaderPolishProbeActivity>()
    private fun probe(name: String) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onRoot().performTouchInput { click() }
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("排版设置").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("排版设置").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("阅读排版").assertIsDisplayed()
        val panel = compose.onNodeWithTag("reading-settings-panel").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val dialog = compose.onNode(isDialog()).fetchSemanticsNode().boundsInRoot
        if (name.endsWith("phone")) {
            org.junit.Assert.assertTrue("The upper half must remain readable", panel.top >= dialog.height * .5f)
        } else {
            org.junit.Assert.assertTrue("Use the right-hand rail", panel.left >= dialog.width * .5f)
        }
        val root = generateSequence(File(System.getProperty("user.dir")!!)) { it.parentFile }.first { File(it,"gradlew.bat").exists() }
        val path = File(root,"artifacts/motion-polish/$name.png").apply { parentFile!!.mkdirs() }
        compose.onNode(isDialog()).captureRoboImage(path.absolutePath)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("关闭阅读排版").performClick()
        compose.mainClock.advanceTimeByFrame()
        // The shared sheet immediately hides exiting controls from accessibility,
        // but keeps painting the actual card until its departure clock has finished.
        compose.onNodeWithText("阅读排版").assertDoesNotExist()
        compose.onNodeWithText("阅读排版", useUnmergedTree = true).assertExists()
        compose.onNode(isDialog()).assertExists()
        compose.mainClock.advanceTimeUntil(timeoutMillis = 2000) {
            compose.onAllNodesWithText("阅读排版", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
        compose.onNodeWithText("阅读排版", useUnmergedTree = true).assertDoesNotExist()
        compose.onNode(isDialog()).assertDoesNotExist()
    }
    @Test fun phoneTypographyRetainsControlsAndWaitsForExit() = probe("novel-glass-phone")
    @Test @Config(qualifiers = "zh-rCN-w1280dp-h800dp-160dpi")
    fun tabletTypographyUsesTheRightPanelAndKeepsTextReadable() = probe("novel-glass-tablet")

    @Test fun typographySlidersUseTheReaderPreferencesAndResetTogether() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onRoot().performTouchInput { click() }
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("排版设置").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("排版设置").performClick()
        val prefs = com.example.data.PreferencesManager(compose.activity)
        val change = androidx.compose.ui.semantics.SemanticsActions.SetProgress
        fun set(label: String, value: Float) {
            val slider = compose.onNode(hasContentDescription(label) and SemanticsMatcher.keyIsDefined(change))
            slider.performScrollTo().assertIsDisplayed().performSemanticsAction(change) {
                org.junit.Assert.assertTrue(it(value))
            }
            compose.waitForIdle()
        }
        set("亮度", .65f)
        set("行间距", 35f)
        set("页边距", 29f)
        compose.runOnIdle {
            org.junit.Assert.assertEquals(.65f, prefs.readerBrightness, .001f)
            org.junit.Assert.assertEquals(35f, prefs.lineHeight, .001f)
            org.junit.Assert.assertEquals(29, prefs.marginHorizontal)
        }
        // The header is pinned: reset remains visible after the body has scrolled.
        compose.onNodeWithText("重置").assertIsDisplayed().performClick()
        compose.runOnIdle {
            org.junit.Assert.assertEquals(1f, prefs.readerBrightness, .001f)
            org.junit.Assert.assertEquals(28f, prefs.lineHeight, .001f)
            org.junit.Assert.assertEquals(16, prefs.marginHorizontal)
        }
    }

    @Test fun moreMenuDoesNotDuplicateTypographySettings() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onRoot().performTouchInput { click() }
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("更多").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("排版设置").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("全文搜索").assertIsDisplayed()
        compose.onNodeWithText("排版设置").assertDoesNotExist()
        compose.onNode(hasContentDescription("排版设置") and hasAnyAncestor(isDialog())).assertDoesNotExist()
    }

    @Test fun bottomDockKeepsPaperThemeAndGetsOutOfTheWay() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1000)
        compose.onRoot().performTouchInput { click() }
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("夜间模式").fetchSemanticsNodes().isNotEmpty() }
        val prefs = com.example.data.PreferencesManager(compose.activity)
        compose.onNodeWithContentDescription("目录").assertIsDisplayed()
        compose.onNodeWithContentDescription("听书").assertIsDisplayed()
        compose.onNodeWithContentDescription("夜间模式").performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(3, prefs.readerTheme) }
        compose.onNodeWithContentDescription("日间模式").performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(2, prefs.readerTheme) }
        compose.onNodeWithContentDescription("排版设置").performClick()
        compose.onNodeWithText("阅读排版").assertExists()
        compose.onNodeWithContentDescription("更多").assertDoesNotExist()
        compose.onNodeWithContentDescription("关闭阅读排版").performClick()
        compose.onNodeWithContentDescription("排版设置").assertIsDisplayed()
    }
}
