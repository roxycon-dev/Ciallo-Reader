package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.compositeOver
import com.example.ui.theme.paperColorScheme
import com.example.ui.theme.themeTextContrast
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.material3.Surface
import com.example.source.network.NetworkSettings
import com.example.source.network.ProxyMode
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.PreferencesManager
import com.example.ui.adaptive.WindowPosture
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w1280dp-h800dp-mdpi")
class TabletSettingsWorkspaceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private fun screen(content: @Composable () -> Unit) {
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalReduceMotion provides true,
                ) {
                    Surface(Modifier.fillMaxSize().padding(top = 24.dp, bottom = 24.dp)) { content() }
                }
            }
        }
    }

    @Test fun horizontalDirectoryFiltersTheRealSettingsAndKeepsIndependentNavigation() {
        val prefs = PreferencesManager(compose.activity)
        var opens = 0
        screen {
            SettingsTabScreen(prefs, emptyList(), onBack = {}, onOpenNetworkToolbox = { opens++ })
        }
        val directory = compose.onNodeWithTag("settings_workspace_directory").assertIsDisplayed()
        val panel = compose.onNodeWithTag("settings_content").assertIsDisplayed()
        assertTrue(directory.fetchSemanticsNode().boundsInRoot.right < panel.fetchSemanticsNode().boundsInRoot.left)
        val network = compose.onNodeWithTag("settings_group_Network")
        network.performClick()
        network.assertIsSelected()
        compose.onNodeWithTag("network_toolbox_entry").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, opens) }
        compose.onNodeWithContentDescription("返回").assertIsDisplayed()
        compose.onNodeWithTag("settings_group_Accounts").performClick()
        compose.onNodeWithTag("credential_vault_entry").assertIsDisplayed()
        compose.onNodeWithTag("network_toolbox_entry").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w800dp-h1280dp-mdpi")
    fun portraitUsesOneCanvasWithPairedCardsAndPersistentBack() {
        val prefs = PreferencesManager(compose.activity)
        screen { SettingsTabScreen(prefs, emptyList(), onBack = {}) }
        compose.onNodeWithTag("settings_workspace_directory").assertDoesNotExist()
        val settings = compose.onNodeWithTag("settings_content")
        settings.performScrollToNode(hasText("方向锁定"))
        val direction = compose.onNodeWithText("方向锁定").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val quality = compose.onNodeWithText("渲染画质").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(direction.left != quality.left)
        settings.performScrollToNode(hasText("界面语言"))
        compose.onNodeWithText("界面语言").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").assertIsDisplayed()
    }

    @Test fun appearanceInspectorUsesLiveThemeOverOppositeWallpaperAndKeepsPaletteClickable() {
        val prefs = PreferencesManager(compose.activity)
        val dark = mutableStateOf(false)
        val primary = mutableStateOf(2)
        var paletteOpens = 0
        var expected = Color.Unspecified
        compose.setContent {
            MyApplicationTheme(darkTheme = dark.value, colorPrimaryIndex = primary.value) {
                expected = MaterialTheme.colorScheme.background
                val wallpaper = if (dark.value) Color.White else Color.Black
                CompositionLocalProvider(
                    LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalReduceMotion provides true,
                    LocalAppBackgroundActive provides true,
                    LocalBackgroundTone provides if (dark.value) 1f else 0f,
                ) {
                    Box(Modifier.fillMaxSize().background(wallpaper)) {
                        SettingsTabScreen(
                            prefs, emptyList(), onBack = {},
                            onOpenThemePalette = { paletteOpens++ },
                        )
                    }
                }
            }
        }
        fun assertPanelAndOpenPalette() {
            val panel = compose.onNodeWithTag("settings_content").assertIsDisplayed()
            // Deliberately select the inset before any section header or card.
            val bounds = panel.fetchSemanticsNode().boundsInWindow
            compose.runOnIdle {
                val view = compose.activity.window.decorView
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                try {
                    view.draw(Canvas(bitmap))
                    assertEquals(expected.toArgb(), bitmap.getPixel(bounds.left.toInt() + 4, bounds.top.toInt() + 4))
                } finally {
                    bitmap.recycle()
                }
            }
            compose.onNodeWithTag("settings_group_Appearance").assertIsSelected()
            compose.onNodeWithText("主题配色方案").assertIsDisplayed().performClick()
        }
        assertPanelAndOpenPalette()
        compose.runOnIdle { dark.value = true; primary.value = 0 }
        assertPanelAndOpenPalette()
        compose.runOnIdle { assertEquals(2, paletteOpens) }
    }

    @Test fun allThemePalettesKeepInspectorTextAtLeastFourPointFiveToOne() {
        for (dark in listOf(false, true)) for (primary in 0..4) for (accent in 0..4) {
            val colors = paperColorScheme(dark, primary, accent)
            val ink = if (dark) Color.White else Color(0xFF1A1A1E)
            val panel = colors.background
            assertTrue(themeTextContrast(ink.copy(alpha = .62f).compositeOver(panel), panel) >= 4.5f)
            for (paper in listOf(panel, colors.surface, colors.surfaceVariant)) {
                assertTrue(themeTextContrast(colors.onSurface, paper) >= 4.5f)
                assertTrue(themeTextContrast(colors.onSurfaceVariant, paper) >= 4.5f)
            }
        }
    }

    @Test fun landscapeProxyFieldsAreReachableWhileFocusLeavesTheRightInspectorUsable() {
        screen {
            NetworkToolboxPage(
                settings = NetworkSettings(proxyMode = ProxyMode.HTTP, proxyHost = "local.test", proxyPort = 8080),
                update = { error("Do not store settings in the layout test") },
                probe = { error("Do not contact a server in the layout test") },
                onBack = {},
            )
        }
        val host = compose.onNodeWithTag("network_host").assertIsDisplayed()
        val port = compose.onNodeWithTag("network_port").assertIsDisplayed()
        val link = compose.onNodeWithTag("network_link").assertIsDisplayed()
        val hostBounds = host.fetchSemanticsNode().boundsInRoot
        val portBounds = port.fetchSemanticsNode().boundsInRoot
        assertTrue(hostBounds.right <= portBounds.left)
        assertTrue(portBounds.right < link.fetchSemanticsNode().boundsInRoot.left)
        assertTrue(hostBounds.top >= 24)
        host.performClick().assertIsFocused().performTextReplacement("example.invalid")
        port.performClick().assertIsFocused().performTextReplacement("8765")
        compose.onNodeWithTag("network_toolbox").performScrollToNode(hasTestTag("network_ipv4"))
        compose.onNodeWithTag("network_ipv4").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").assertIsDisplayed()
    }

    @Test fun compactHeightAndInsufficientContentWidthCannotTriggerWorkspace() {
        assertTrue(settingsUsesWorkspace(WindowPosture.TABLET_LANDSCAPE, 940.dp))
        assertFalse(settingsUsesWorkspace(WindowPosture.TABLET_LANDSCAPE, 880.dp))
        assertFalse(settingsUsesWorkspace(WindowPosture.PHONE_LANDSCAPE, 914.dp))
        assertFalse(settingsUsesWorkspace(WindowPosture.TABLET_PORTRAIT, 800.dp))
    }

    @Test fun splashDecodeKeepsNativeSmallArtAndBoundsOversizedImages() {
        assertEquals(1, splashPosterSampleSize(320, 640, 1280, 800))
        assertEquals(4, splashPosterSampleSize(2400, 4000, 1280, 800))
        val sample = splashPosterSampleSize(16_000, 12_000, 1280, 800)
        assertTrue(sample > 1 && (sample and (sample - 1)) == 0)
        assertTrue((16_000L / sample) * (12_000L / sample) <= 8_000_000L)
    }
}
