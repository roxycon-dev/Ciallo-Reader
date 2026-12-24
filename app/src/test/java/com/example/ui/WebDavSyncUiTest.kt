package com.example.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasTestTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.BackupManager
import com.example.data.PreferencesManager
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.i18n.LocalStrings
import com.example.i18n.StringTable
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w390dp-h920dp-mdpi")
class WebDavSyncUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Before
    fun resetLocale() {
        AppLocale.language = AppLanguage.ZH
    }

    @Test
    fun webDavSyncScreenDisplaysSectionsAndOpensServerConfig() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val backup = BackupManager(context, PreferencesManager(context))
        var openedServer = false

        compose.setContent {
            CompositionLocalProvider(
                LocalStrings provides StringTable(AppLanguage.ZH),
                LocalRenderQuality provides RenderQuality.MID,
            ) {
                MyApplicationTheme {
                    WebDavSyncScreen(
                        backupManager = backup,
                        onOpenServerConfig = { openedServer = true },
                        onBack = {},
                    )
                }
            }
        }

        compose.onNodeWithTag("webdav_sync_screen").assertIsDisplayed()
        compose.onNodeWithTag("webdav_server_entry").assertIsDisplayed().performClick()
        assertTrue(openedServer)
    }

    @Test
    fun webDavServerScreenValidatesUrlAndAppliesNutstorePreset() {
        compose.setContent {
            CompositionLocalProvider(
                LocalStrings provides StringTable(AppLanguage.ZH),
                LocalRenderQuality provides RenderQuality.MID,
            ) {
                MyApplicationTheme {
                    WebDavServerScreen(onBack = {})
                }
            }
        }

        compose.onNodeWithTag("webdav_server_screen").assertIsDisplayed()
        compose.onNodeWithTag("webdav_url_input").performTextInput("not-a-url")
        compose.onNodeWithTag("webdav_save_test_btn").performClick()
        compose.onNodeWithText("请输入完整的 http:// 或 https:// 地址").assertIsDisplayed()

        compose.onNodeWithText("坚果云").performClick()
        compose.onNodeWithText("https://dav.jianguoyun.com/dav/").assertIsDisplayed()
    }

    @Test
    fun settingsTabDisplaysWebDavEntryAndTriggersCallback() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = PreferencesManager(context)
        var openedWebDav = false

        compose.setContent {
            CompositionLocalProvider(
                LocalStrings provides StringTable(AppLanguage.ZH),
                LocalRenderQuality provides RenderQuality.MID,
            ) {
                MyApplicationTheme {
                    SettingsTabScreen(
                        prefs = prefs,
                        categories = emptyList(),
                        onOpenWebDavSync = { openedWebDav = true },
                    )
                }
            }
        }

        compose.onNodeWithTag("settings_content")
            .performScrollToNode(hasTestTag("webdav_sync_entry"))
        compose.onNodeWithTag("webdav_sync_entry").assertIsDisplayed().performClick()
        assertTrue(openedWebDav)
    }
}
