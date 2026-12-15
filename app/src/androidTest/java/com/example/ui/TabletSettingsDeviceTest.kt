package com.example.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.PreferencesManager
import com.example.source.network.NetworkSettings
import com.example.source.network.ProxyMode
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Run once on each isolated AVD viewport: 800x1280 at mdpi, then 1280x800 at mdpi.
 * Orientation, display size, device settings, accounts and source registry are not changed.
 */
@RunWith(AndroidJUnit4::class)
class TabletSettingsDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val fixture: Context by lazy {
        object : ContextWrapper(compose.activity) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("tablet_settings_fixture_$name", mode)
        }
    }

    private fun screen(dark: () -> Boolean = { false }, wallpaper: Boolean = false, body: @Composable () -> Unit) {
        compose.setContent {
            MyApplicationTheme(darkTheme = dark(), colorPrimaryIndex = if (dark()) 0 else 2) {
                CompositionLocalProvider(
                    LocalContext provides fixture,
                    LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalReduceMotion provides true,
                    LocalHapticsEnabled provides false,
                    LocalAppBackgroundActive provides wallpaper,
                    LocalBackgroundTone provides if (dark()) 1f else 0f,
                ) {
                    if (wallpaper) {
                        Box(Modifier.fillMaxSize().background(if (dark()) Color.White else Color.Black)) { body() }
                    } else {
                        Surface(Modifier.fillMaxSize()) { body() }
                    }
                }
            }
        }
    }

    private fun capture(
        width: Int,
        height: Int,
        suffix: String = "",
        inspector: Rect? = null,
        inspectorColor: Color = Color.Unspecified,
    ) {
        compose.waitForIdle()
        val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot()) { "No display screenshot" }
        try {
            assertEquals("Configure the isolated AVD to a supported rotation", width, image.width)
            assertEquals(height, image.height)
            if (inspector != null) {
                val windowOffset = compose.runOnIdle {
                    val screen = IntArray(2)
                    val window = IntArray(2)
                    val decor = compose.activity.window.decorView
                    decor.getLocationOnScreen(screen)
                    decor.getLocationInWindow(window)
                    screen[0] - window[0] to screen[1] - window[1]
                }
                val actual = image.getPixel(
                    inspector.left.toInt() + windowOffset.first + 4,
                    inspector.top.toInt() + windowOffset.second + 4,
                )
                assertEquals("Inspector must paint its active theme color", inspectorColor.toArgb(), actual)
            }
            val path = File(instrumentation.targetContext.cacheDir, "tablet-settings-$width$suffix.png")
            path.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            assertTrue(path.length() > 1_024)
        } finally {
            image.recycle()
        }
    }

    @Test fun responsiveWorkspaceAndSyntheticProxyForm() {
        val viewport = compose.runOnIdle {
            val display = compose.activity.resources.displayMetrics
            assertEquals("Use mdpi (160dpi) on the isolated AVD", 1f, display.density, 0.01f)
            val width = compose.activity.resources.configuration.screenWidthDp
            when (width) {
                in 775..805 -> 800 to 1280
                in 1240..1290 -> 1280 to 800
                else -> error("Expected 800x1280 or 1280x800 AVD, measured widthDp=$width")
            }
        }
        val landscape = viewport.first > viewport.second
        val prefs = PreferencesManager(fixture)
        val network = mutableStateOf(false)
        val dark = mutableStateOf(false)
        var panelColor = Color.Unspecified
        screen(dark = { dark.value }, wallpaper = landscape) {
            panelColor = MaterialTheme.colorScheme.background
            if (!network.value) SettingsTabScreen(
                prefs, categories = emptyList(), onBack = {},
                onOpenThemePalette = {}, onOpenCardTweaks = {},
                onOpenNetworkToolbox = { network.value = true },
            ) else NetworkToolboxPage(
                settings = NetworkSettings(proxyMode = ProxyMode.HTTP, proxyHost = "example.invalid", proxyPort = 8080),
                update = { error("Layout test must not store proxy settings") },
                probe = { error("Layout test must not contact a server") },
                onBack = { network.value = false },
            )
        }
        val directory = compose.onNodeWithTag("settings_workspace_directory")
        val detail = compose.onNodeWithTag("settings_content")
        val networkEntry = compose.onNodeWithTag("network_toolbox_entry")
        if (landscape) {
            directory.assertIsDisplayed()
            assertTrue(directory.fetchSemanticsNode().boundsInRoot.right <= detail.fetchSemanticsNode().boundsInRoot.left)
            networkEntry.assertDoesNotExist()
            compose.onNodeWithTag("settings_group_Appearance").assertIsSelected()
            for ((night, suffix) in listOf(false to "-appearance-day", true to "-appearance-night")) {
                compose.runOnIdle { dark.value = night }
                val bounds = detail.assertIsDisplayed().fetchSemanticsNode().boundsInWindow
                capture(viewport.first, viewport.second, suffix, bounds, compose.runOnIdle { panelColor })
            }
            compose.runOnIdle { dark.value = false }
            val accounts = compose.onNodeWithTag("settings_group_Accounts")
            accounts.performClick().assertIsSelected()
            compose.onNodeWithTag("credential_vault_entry").assertIsDisplayed()
            val networkGroup = compose.onNodeWithTag("settings_group_Network")
            networkGroup.performClick().assertIsSelected()
            networkEntry.assertIsDisplayed()
            capture(viewport.first, viewport.second)
        } else {
            directory.assertDoesNotExist()
            capture(viewport.first, viewport.second)
            detail.performScrollToNode(hasTestTag("settings_rotation_card"))
            compose.onNodeWithTag("settings_rotation_card").assertIsDisplayed()
            detail.performScrollToNode(hasTestTag("settings_language_card"))
            compose.onNodeWithTag("settings_language_card").assertIsDisplayed()
            compose.onNodeWithTag("settings_header").assertIsDisplayed()
            detail.performScrollToNode(hasTestTag("network_toolbox_entry"))
        }
        networkEntry.performClick()
        val host = compose.onNodeWithTag("network_host").assertIsDisplayed()
        val port = compose.onNodeWithTag("network_port").assertIsDisplayed()
        val hostBounds = host.fetchSemanticsNode().boundsInRoot
        val portBounds = port.fetchSemanticsNode().boundsInRoot
        if (landscape) assertTrue(hostBounds.right <= portBounds.left)
        else assertTrue(hostBounds.bottom <= portBounds.top)
        host.performTouchInput { click() }
        host.assertIsFocused().performTextReplacement("layout-fixture.invalid")
        if (InstrumentationRegistry.getArguments().getString("checkIme") == "true") {
            compose.waitUntil(8_000) {
                ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) == true
            }
            host.assertIsDisplayed()
        }
        port.performTouchInput { click() }
        port.assertIsFocused().performTextReplacement("8799")
        port.assertIsDisplayed()
    }
}
