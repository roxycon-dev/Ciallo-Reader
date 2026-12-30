package com.example.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.comments.*
import com.example.data.PreferencesManager
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuDecorativeMotion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w420dp-h1000dp-160dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CommentSettingsScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val directory = TemporaryFolder()

    @Test fun entryOpensSettingsAndReflectsChangesOnReturn() {
        val prefs = preferences()
        val repository = repository()
        var opened = 0
        show {
            var settings by remember { mutableStateOf(false) }
            if (settings) CommentSettingsScreen(prefs, repository) { settings = false }
            else NovelCommentSettingsEntry(prefs, repository) { opened++; settings = true }
        }
        compose.onNodeWithText("12/12").assertIsDisplayed()
        compose.onNodeWithText("小说评论").performClick()
        assertEquals(1, opened)
        compose.onNodeWithContentDescription("小说评论").assertIsOn().performClick()
        compose.onNodeWithText("小说评论源").assertDoesNotExist()
        compose.onNodeWithText("漫画评论源").assertDoesNotExist()
        compose.onNodeWithText("账号").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("关").assertIsDisplayed()
        assertFalse(prefs.novelCommentsEnabled)
    }

    @Test fun switchesUpdateThePreviewAndPersistSourceSelection() {
        val prefs = preferences()
        val repository = repository()
        show { CommentSettingsScreen(prefs, repository, onBack = {}) }

        val novelGrid = repository.novelProviderDescriptors().map { source ->
            compose.onNode(hasText(source.name) and hasClickAction()).assertIsOn().fetchSemanticsNode().boundsInRoot
        }.chunked(2)
        assertEquals(4, novelGrid.size)
        for ((left, right) in novelGrid) {
            assertEquals(left.top, right.top, 0.5f)
            assertTrue(left.right < right.left)
        }
        assertTrue(novelGrid.zipWithNext().all { (first, second) -> first.first().bottom < second.first().top })

        val list = compose.onNode(hasScrollAction())
        for ((label, tag) in listOf("下划线" to "Underline", "段尾气泡" to "Pill", "热力边条" to "Rail")) {
            list.performScrollToNode(hasText(label))
            compose.onNodeWithContentDescription(label).assertIsOn().performClick().assertIsOff()
            compose.onNodeWithTag("comment-preview-$tag").assertExists()
        }
        assertFalse(prefs.showCommentUnderlines)
        assertFalse(prefs.showParagraphCommentBadges)
        assertFalse(prefs.showCommentHeatRail)
        list.performScrollToNode(hasText("页脚气泡"))
        compose.onNodeWithContentDescription("页脚气泡").assertIsOn().performClick().assertIsOff()
        assertFalse(prefs.showChapterCommentFooter)
        list.performScrollToNode(hasText("晋江文学城"))
        val tile = compose.onNode(hasText("晋江文学城") and hasClickAction())
        compose.onNode(hasText("AniList") and hasClickAction()).assertIsOn()
        tile.assertIsOn().performClick().assertIsOff()
        compose.onNodeWithText("11/12").assertIsDisplayed()
        assertFalse(prefs.isCommentProviderEnabled("jjwxc"))
        tile.performClick().assertIsOn()
        compose.onNodeWithText("12/12").assertIsDisplayed()
    }

    @Test fun aggregateSwitchDefaultsOnAndPersists() {
        val prefs = preferences()
        show { CommentSettingsScreen(prefs, repository(), onBack = {}) }
        assertTrue(prefs.commentAggregateEnabled)
        compose.onNodeWithContentDescription("聚合多评论源").assertIsOn().performClick().assertIsOff()
        assertFalse(PreferencesManager(RuntimeEnvironment.getApplication()).commentAggregateEnabled)
        compose.onNodeWithContentDescription("聚合多评论源").performClick().assertIsOn()
        assertTrue(prefs.commentAggregateEnabled)
    }

    @Test fun highlightThresholdChipsPersistAndCollapseWithUnderlines() {
        val prefs = preferences().apply { commentHighlightMinCount = 0 }
        show { CommentSettingsScreen(prefs, repository(), onBack = {}) }
        val list = compose.onNode(hasScrollAction())
        list.performScrollToNode(hasText("划线显示门槛"))
        compose.onNodeWithTag("comment-highlight-threshold-100").assertIsDisplayed().performClick()
        assertEquals(100, PreferencesManager(RuntimeEnvironment.getApplication()).commentHighlightMinCount)
        compose.onNodeWithTag("comment-highlight-threshold-1000").performClick()
        assertEquals(1000, prefs.commentHighlightMinCount)
        compose.onNodeWithTag("comment-highlight-threshold-0").performClick()
        assertEquals(0, prefs.commentHighlightMinCount)
        compose.onNodeWithContentDescription("下划线").performClick()
        compose.onNodeWithTag("comment-highlight-threshold-100").assertDoesNotExist()
    }

    @Test fun keyDialogKeepsTheSecretMaskedAndCanSaveAndClearIt() {
        val values = mutableMapOf<String, String>()
        val secrets = CommentSecretStore(values::get, values::set, { values.remove(it) })
        val prefs = preferences()
        val repository = repository(secrets)
        show { CommentSettingsScreen(prefs, repository, onBack = {}) }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("账号"))
        compose.onNodeWithText("账号").assertIsDisplayed()
        compose.onNodeWithText("微信读书 API Key").assertDoesNotExist()
        compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("API Key"))
        compose.onNodeWithContentDescription("API Key").assertIsDisplayed().performTouchInput { click() }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("微信读书 API Key").assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("wrk-example1234")
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("密钥已保存")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("wrk-example1234").assertDoesNotExist()
        compose.onNodeWithText("wrk-****1234").assertIsDisplayed()
        compose.onNodeWithText("测试连接").assertIsEnabled()
        compose.onNodeWithText("清除").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("密钥已清除")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(null, runBlocking { secrets.readWeReadApiKey() })
    }

    private fun preferences() = PreferencesManager(RuntimeEnvironment.getApplication()).apply {
        novelCommentsEnabled = true
        showParagraphCommentBadges = true
        showCommentUnderlines = true
        commentHighlightMinCount = 0
        showCommentHeatRail = true
        showChapterCommentFooter = true
        disabledCommentProviders = emptySet()
    }

    private fun repository(secrets: CommentSecretStore = CommentSecretStore({ null }, { _, _ -> }, {})) =
        NovelCommentRepository(
            CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")),
            listOf(WeReadCommentProvider(secrets), DoubanCommentProvider(), QidianCommentProvider(), JjwxcCommentProvider(),
                ZonghengCommentProvider(), K17CommentProvider(), Wenku8CommentProvider(), IhuabenCommentProvider(),
                BangumiCommentProvider(), TencentComicCommentProvider(), AniListCommentProvider(), KitsuCommentProvider()),
            secretStore = secrets,
        )

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides true, LocalReduceMotion provides true,
                    content = content)
            }
        }
    }
}
