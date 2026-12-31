package com.example.data

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ApplicationProvider
import com.example.ui.SettingsTabScreen
import com.example.ui.comic.ComicBgType
import com.example.ui.comic.ComicReaderConfig
import com.example.ui.reader.resolveReaderPaper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w393dp-h873dp")
class DarkThemeModeTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("novel_reader_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun resolveDarkThemeCoversAllSixCombinations() {
        assertFalse(resolveDarkTheme(PreferencesManager.DARK_MODE_FOLLOW_SYSTEM, false))
        assertTrue(resolveDarkTheme(PreferencesManager.DARK_MODE_FOLLOW_SYSTEM, true))
        assertFalse(resolveDarkTheme(PreferencesManager.DARK_MODE_LIGHT, false))
        assertFalse(resolveDarkTheme(PreferencesManager.DARK_MODE_LIGHT, true))
        assertTrue(resolveDarkTheme(PreferencesManager.DARK_MODE_DARK, false))
        assertTrue(resolveDarkTheme(PreferencesManager.DARK_MODE_DARK, true))
    }

    @Test
    fun readerFollowsEffectiveAppearanceAndPreservesExplicitChoices() {
        val prefs = PreferencesManager(context)
        assertEquals(READER_THEME_FOLLOW_APP, prefs.readerTheme)
        assertEquals(1, resolveReaderPaper(prefs.readerTheme, false))
        assertEquals(3, resolveReaderPaper(prefs.readerTheme, true))
        prefs.readerTheme = 9
        assertEquals(9, resolveReaderPaper(prefs.readerTheme, true))

        val comic = ComicReaderConfig.fromJson(ComicReaderConfig().toJson()).bgType
        assertEquals(ComicBgType.WHITE, comic.resolve(false))
        assertEquals(ComicBgType.BLACK, comic.resolve(true))
        assertEquals(ComicBgType.PAPER, ComicBgType.PAPER.resolve(true))
    }

    @Test
    fun preferencesDefaultMigrateClampAndSyncLegacyAutoNightMode() {
        val prefs = PreferencesManager(context)
        assertEquals(PreferencesManager.DARK_MODE_FOLLOW_SYSTEM, prefs.darkThemeMode)
        assertFalse(prefs.autoNightMode)

        val sp = context.getSharedPreferences("novel_reader_prefs", Context.MODE_PRIVATE)
        sp.edit().clear().putBoolean("auto_night_mode", true).commit()
        assertEquals(PreferencesManager.DARK_MODE_DARK, prefs.darkThemeMode)
        assertTrue(prefs.autoNightMode)

        sp.edit().clear().putBoolean("auto_night_mode", false).commit()
        assertEquals(PreferencesManager.DARK_MODE_LIGHT, prefs.darkThemeMode)
        assertFalse(prefs.autoNightMode)

        prefs.darkThemeMode = 99
        assertEquals(PreferencesManager.DARK_MODE_DARK, prefs.darkThemeMode)
        assertTrue(prefs.autoNightMode)

        prefs.darkThemeMode = -5
        assertEquals(PreferencesManager.DARK_MODE_FOLLOW_SYSTEM, prefs.darkThemeMode)
        assertFalse(prefs.autoNightMode)

        prefs.autoNightMode = true
        assertEquals(PreferencesManager.DARK_MODE_DARK, prefs.darkThemeMode)
        prefs.autoNightMode = false
        assertEquals(PreferencesManager.DARK_MODE_LIGHT, prefs.darkThemeMode)

        assertEquals("int", BackupArchive.settingType(PreferencesManager.DARK_THEME_MODE))
    }

    @Test
    fun settingsTabScreenRendersThreeWayDarkModeSelectorAndInvokesCallback() {
        val prefs = PreferencesManager(context)
        val changes = mutableListOf<Int>()
        compose.setContent {
            MaterialTheme {
                SettingsTabScreen(
                    prefs = prefs,
                    categories = emptyList(),
                    darkThemeModeVal = PreferencesManager.DARK_MODE_FOLLOW_SYSTEM,
                    onDarkThemeModeChange = { changes += it },
                )
            }
        }
        val grid = compose.onNodeWithTag("settings_content")
        grid.performScrollToKey("settings-视觉护眼")
        compose.onNodeWithText("深色模式").assertIsDisplayed()
        compose.onNodeWithTag("settings_dark_mode_selector").assertIsDisplayed()
        compose.onNodeWithText("跟随系统").assertIsDisplayed()
        compose.onNodeWithText("浅色").assertIsDisplayed()
        compose.onNodeWithText("深色").assertIsDisplayed()

        compose.onNodeWithText("深色").performClick()
        compose.runOnIdle { assertEquals(listOf(PreferencesManager.DARK_MODE_DARK), changes) }

        compose.onNodeWithText("浅色").performClick()
        compose.runOnIdle {
            assertEquals(listOf(PreferencesManager.DARK_MODE_DARK, PreferencesManager.DARK_MODE_LIGHT), changes)
        }

        compose.onNodeWithText("跟随系统").performClick()
        compose.runOnIdle {
            assertEquals(
                listOf(
                    PreferencesManager.DARK_MODE_DARK,
                    PreferencesManager.DARK_MODE_LIGHT,
                    PreferencesManager.DARK_MODE_FOLLOW_SYSTEM,
                ),
                changes,
            )
        }
    }
}
