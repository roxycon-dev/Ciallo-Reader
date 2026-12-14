package com.example.ui.adaptive

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.StatisticsScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.*
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Run at mdpi with an externally configured window. Never changes the device's settings. */
@RunWith(AndroidJUnit4::class)
class TabletShellDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun livePostureNavigatesAndShowsBoundedModal() {
        val dialog = mutableStateOf(false)
        var measuredWidth = 0
        var measuredHeight = 0
        var measuredPosture: WindowPosture? = null
        val tabs = listOf(AppTabItem("发现", Icons.Outlined.Explore),
            AppTabItem("书库", Icons.Outlined.LibraryBooks), AppTabItem("书架", Icons.Outlined.MenuBook),
            AppTabItem("统计", Icons.Outlined.BarChart), AppTabItem("设置", Icons.Outlined.Settings))
        compose.setContent {
            MyApplicationTheme {
                val posture = rememberWindowPosture()
                val config = LocalConfiguration.current
                val rail = usesNavigationRail(posture, false)
                SideEffect {
                    measuredWidth = config.screenWidthDp
                    measuredHeight = config.screenHeightDp
                    measuredPosture = posture
                }
                CompositionLocalProvider(LocalWenkuReduceMotion provides true,
                    LocalRenderQuality provides RenderQuality.LOW) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().padding(start = if (rail) AppRailWidth else 0.dp)) {
                                StatisticsScreen(emptyList(), remember { MutableStateFlow(5400L) })
                            }
                            if (rail) Box(Modifier.align(Alignment.CenterStart)) {
                                AppNavigationRail(tabs, 3, { dialog.value = true })
                            } else AppBottomTabBar(tabs, 3, { dialog.value = true }, Modifier.align(Alignment.BottomCenter))
                            if (dialog.value) PullOutAlertDialog(onDismissRequest = { dialog.value = false },
                                modifier = Modifier.testTag("tablet_dialog"),
                                title = { Text("阅读报告") }, text = { Text("阅读统计只展示本次测试的数据。") },
                                confirmButton = { TextButton(onClick = { dialog.value = false }) { Text("知道了") } })
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val expected = windowPosture(measuredWidth, measuredHeight, false)
        assertEquals(expected, measuredPosture)
        val rail = usesNavigationRail(expected, false)
        val viewport = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val tag = if (rail) "app_tab_rail" else "app_tab_bar_surface"
        val dock = compose.onNodeWithTag(tag, true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        if (rail) {
            assertTrue("Rail: " + dock, dock.width in 62f..66f && dock.left < 26f)
        } else if (expected == WindowPosture.TABLET_PORTRAIT) {
            assertEquals(460f, dock.width, 1.5f)
            assertEquals(viewport.center.x, dock.center.x, 1.5f)
        }
        val width = viewport.width.toInt()
        fun capture(prefix: String) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()
            val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                File(compose.activity.cacheDir, "tablet-" + prefix + "-" + width + ".png").outputStream().use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally { bitmap.recycle() }
        }
        capture("stats")
        if (!expected.isCompactHeight) compose.onNodeWithText("设置").performClick()
        else compose.runOnIdle { dialog.value = true }
        val modal = compose.onNodeWithTag("tablet_dialog", useUnmergedTree = true).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        if (expected.isTablet) assertTrue("Modal: " + modal, modal.width in 440f..521f)
        if (measuredWidth < 600) assertEquals(viewport.width * .86f, modal.width, 2f)
        assertEquals(viewport.center.x, modal.center.x, 3f)
        capture("modal")
        compose.onNodeWithText("知道了").assertIsDisplayed().performClick()
        compose.onNodeWithTag("tablet_dialog", true).assertDoesNotExist()
    }
}
