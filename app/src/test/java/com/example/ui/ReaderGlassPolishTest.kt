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
            org.junit.Assert.assertTrue("Keep a live preview above the raised panel",
                panel.top in dialog.height * .25f..dialog.height * .47f)
            org.junit.Assert.assertTrue("Panel must lift off the bottom gesture area",
                panel.bottom <= dialog.height * .90f)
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
        set("行间距", 2.1f)
        set("左右边距", 29f)
        set("上下边距", 24f)
        set("段间距", 13f)
        set("字间距", .08f)
        set("字重", 525f)
        compose.mainClock.advanceTimeBy(160)
        compose.runOnIdle {
            org.junit.Assert.assertEquals(.65f, prefs.readerBrightness, .001f)
            org.junit.Assert.assertEquals(2.1f, prefs.lineHeightMultiplier, .001f)
            org.junit.Assert.assertEquals(24, prefs.marginVertical)
            org.junit.Assert.assertEquals(13f, prefs.paragraphSpacingDp, .001f)
            org.junit.Assert.assertEquals(.08f, prefs.letterSpacingEm, .001f)
            org.junit.Assert.assertEquals(525, prefs.fontWeightValue)
            org.junit.Assert.assertEquals(29, prefs.marginHorizontal)
        }
        // The header is pinned: reset remains visible after the body has scrolled.
        compose.onNodeWithText("重置").assertIsDisplayed().performClick()
        compose.runOnIdle {
            org.junit.Assert.assertEquals(1f, prefs.readerBrightness, .001f)
            org.junit.Assert.assertEquals(1.75f, prefs.lineHeightMultiplier, .001f)
            org.junit.Assert.assertEquals(16, prefs.marginVertical)
            org.junit.Assert.assertEquals(8f, prefs.paragraphSpacingDp, .001f)
            org.junit.Assert.assertEquals(.02f, prefs.letterSpacingEm, .001f)
            org.junit.Assert.assertEquals(400, prefs.fontWeightValue)
            org.junit.Assert.assertEquals(22, prefs.marginHorizontal)
        }
    }

    @Test fun presetsScriptSpacingAndFontLibraryAreReachableWithoutChangingPaperOrBrightness() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onRoot().performTouchInput { click() }
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("排版设置").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("排版设置").performClick()
        val prefs = com.example.data.PreferencesManager(compose.activity)
        val paper = listOf(prefs.readerTheme, prefs.paperTextureStrength, prefs.paperBleedThrough)
        val light = listOf(prefs.readerFollowSystemBrightness, prefs.readerBrightness, prefs.blueLightFilter, prefs.blueLightAlpha)
        fun choose(title: String) { compose.onNodeWithText(title).performScrollTo().assertIsDisplayed().performClick() }
        choose("雅致纸书")
        compose.onNodeWithText("18.5").assertExists()
        compose.runOnIdle {
            org.junit.Assert.assertEquals(1, prefs.fontFamilyIndex)
            org.junit.Assert.assertEquals(1.75f, prefs.lineHeightMultiplier, .001f)
            org.junit.Assert.assertEquals(8f, prefs.paragraphSpacingDp, .001f)
            org.junit.Assert.assertEquals(22, prefs.marginHorizontal)
        }
        choose("紧凑连读")
        compose.runOnIdle {
            org.junit.Assert.assertEquals(17f, prefs.fontSize, .001f)
            org.junit.Assert.assertEquals(1.55f, prefs.lineHeightMultiplier, .001f)
            org.junit.Assert.assertEquals(4f, prefs.paragraphSpacingDp, .001f)
        }
        choose("大字护眼")
        choose("左对齐")
        choose("转繁体")
        choose("显示注音")
        choose("中西文自动间距")
        compose.onNodeWithContentDescription("展开字体列表").performScrollTo().performClick()
        for (label in listOf("导入字体", "霞鹜文楷", "思源宋体", "思源黑体", "朱雀仿宋")) {
            compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithContentDescription("关闭阅读排版").performClick()
        compose.runOnIdle {
            org.junit.Assert.assertEquals(22f, prefs.fontSize, .001f)
            org.junit.Assert.assertEquals(450, prefs.fontWeightValue)
            org.junit.Assert.assertEquals(1.85f, prefs.lineHeightMultiplier, .001f)
            org.junit.Assert.assertEquals(10f, prefs.paragraphSpacingDp, .001f)
            org.junit.Assert.assertEquals(20, prefs.marginHorizontal)
            org.junit.Assert.assertEquals(2, prefs.chineseConversion)
            org.junit.Assert.assertFalse(prefs.showRuby)
            org.junit.Assert.assertFalse(prefs.textAlignJustify)
            org.junit.Assert.assertFalse(prefs.cjkLatinAutoSpace)
            org.junit.Assert.assertEquals(paper, listOf(prefs.readerTheme, prefs.paperTextureStrength, prefs.paperBleedThrough))
            org.junit.Assert.assertEquals(light, listOf(prefs.readerFollowSystemBrightness, prefs.readerBrightness,
                prefs.blueLightFilter, prefs.blueLightAlpha))
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("秋日的風", substring = true).fetchSemanticsNodes().isNotEmpty()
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
        // Pagination prepares actual chapter text off the Compose test clock. Tapping
        // before that content is installed is a tap on the loading surface, not the reader.
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("秋日的风", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { click() }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("夜间模式").fetchSemanticsNodes().isNotEmpty()
        }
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
