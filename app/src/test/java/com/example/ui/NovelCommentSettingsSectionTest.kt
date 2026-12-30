package com.example.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.comments.*
import com.example.data.PreferencesManager
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w420dp-h1400dp-160dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NovelCommentSettingsSectionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val directory = TemporaryFolder()

    @Test fun showsThreeLoginRowsAndKeepsTheWeReadKeyCollapsed() {
        showSettings()
        compose.onNodeWithText("12/12").assertIsDisplayed()
        for (name in listOf("纵横中文网", "17K小说网", "腾讯动漫", "Kitsu")) {
            compose.onAllNodesWithText(name).assertCountEquals(1)
        }
        compose.onAllNodesWithText("AniList").assertCountEquals(1)
        compose.onNodeWithText("账号").assertIsDisplayed()
        for (name in listOf("微信读书", "起点", "豆瓣读书")) {
            compose.onAllNodesWithText(name).assertCountEquals(2)
        }
        val buttons = compose.onAllNodesWithText("登录")
        buttons.assertCountEquals(3)
        repeat(3) { buttons[it].assertIsEnabled().assertIsDisplayed() }
        compose.onNodeWithText("已登录").assertDoesNotExist()
        compose.onNodeWithText("微信读书 API Key").assertDoesNotExist()
        compose.onNodeWithText("测试连接").assertDoesNotExist()
        compose.onNodeWithContentDescription("API Key").assertIsDisplayed().performClick()
        compose.onNodeWithText("微信读书 API Key").assertIsDisplayed()
        compose.onNodeWithText("测试连接").assertIsDisplayed()
    }

    @Test fun showsExitAndStatusForTheOnlyLoggedInAccount() {
        showSettings(loggedIn = "qidian")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("已登录").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("已登录").assertIsDisplayed()
        compose.onNodeWithText("退出").assertIsEnabled().assertIsDisplayed()
        compose.onAllNodesWithText("登录").assertCountEquals(2)
    }

    private fun showSettings(loggedIn: String? = null) {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferencesManager(context).apply { novelCommentsEnabled = true }
        val values = mutableMapOf<String, String>()
        val secrets = CommentSecretStore(values::get, values::set, { values.remove(it) })
        if (loggedIn != null) runBlocking { secrets.saveCookies(loggedIn, "ywguid=12; ywkey=session") }
        val repository = NovelCommentRepository(
            CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")),
            listOf(WeReadCommentProvider(secrets), DoubanCommentProvider(), QidianCommentProvider(), JjwxcCommentProvider(),
                ZonghengCommentProvider(), K17CommentProvider(), Wenku8CommentProvider(), IhuabenCommentProvider(),
                BangumiCommentProvider(), TencentComicCommentProvider(), AniListCommentProvider(), KitsuCommentProvider()),
            secretStore = secrets,
        )
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    NovelCommentSettingsSection(prefs, repository)
                }
            }
        }
    }
}
