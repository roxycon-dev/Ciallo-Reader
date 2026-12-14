package com.example.discover

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.source.SearchBook
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList

/** Real DiscoverScreen, SourceManager and ViewModel. No site, account, or network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
// PaperCrystal uses Outline.Generic clips. Robolectric's legacy renderer does not
// implement the Skia path-intersection hit test used by these physical taps.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiscoverComicSourceNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val calls = CopyOnWriteArrayList<String>()
    private var manageCount = 0
    private var opened: String? = null
    private fun mount(enabled: Boolean = true, login: Boolean = false) {
        val manager = SourceManager()
        val catalog = DiscoverCatalog(declared = true, feeds = listOf(
            DiscoverFeed("explore:0", "首页"),
            DiscoverFeed("ranking:week", "周排行", "ranking", "热门"),
            DiscoverFeed("ranking:month", "月排行", "ranking", "热门")))
        val source = object : DiscoverUiTest.FixtureSource("local-chart") {
            override suspend fun discoverCatalog(resolveDynamic: Boolean) = SourceResult.Success(catalog)
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                val key = query.feedId ?: "missing"
                calls += key
                if (login) return SourceResult.Success(DiscoverPage(supported = false,
                    catalog = catalog, notice = "该源需要登录：请在书源管理中登录"))
                val home = key in listOf("native", "explore:0", "part:0:ab")
                val directory = if (home) catalog.copy(refreshedParts = "part:0:",
                    feeds = catalog.feeds + DiscoverFeed("part:0:ab", "编辑精选", "recommend")) else catalog
                val title = when (key) {
                    "ranking:week" -> "纸鸢周榜"
                    "ranking:month" -> "纸鸢月榜"
                    "part:0:ab" -> "纸鸢特选"
                    else -> "纸鸢首页"
                }
                return SourceResult.Success(DiscoverPage(entries = listOf(DiscoverEntry(
                    SearchBook(key, id, title, "编者"), nativeOrder = 1, native = true)), catalog = directory))
            }
        }
        runBlocking { manager.registerSource(source, defaultEnabled = enabled) }
        DiscoverStore(compose.activity).prefs.edit().clear().putString("last_source", source.id)
            .putString("layout", "LIST").putBoolean("cache", false).apply()
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                    DiscoverScreen(manager, emptyList(), emptySet(), { _, _ -> }, { opened = it.id },
                        {}, { manageCount++ })
                }
            }
        }
    }

    private fun awaitText(text: String) {
        try {
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (error: ComposeTimeoutException) {
            throw AssertionError("Missing $text; feeds=$calls\n${compose.onRoot().printToString()}", error)
        }
        compose.waitForIdle()
    }

    @Test fun sourceTabsDispatchWeekMonthAndDynamicRecommendationThenOpenTheSelectedBook() {
        mount()
        awaitText("纸鸢首页")
        val rail = hasAnyAncestor(hasTestTag("discover_dimension_tabs"))
        compose.onNode(rail and hasText("推荐")).assertIsSelected()
        compose.onNode(rail and hasText("更新")).assertDoesNotExist()
        compose.onNode(rail and hasText("榜单")).assertIsDisplayed().performTouchInput { click() }
        awaitText("纸鸢周榜")
        compose.onNodeWithText("周排行").assertIsSelected()
        compose.onNodeWithText("月排行").assertIsDisplayed().performTouchInput { click() }
        awaitText("纸鸢月榜")
        compose.onNodeWithText("月排行").assertIsSelected()
        compose.onNode(rail and hasText("推荐")).assertIsDisplayed().performTouchInput { click() }
        awaitText("纸鸢首页")
        compose.onNodeWithText("编辑精选").assertIsDisplayed().performTouchInput { click() }
        awaitText("纸鸢特选")
        compose.onNode(hasText("纸鸢特选") and hasClickAction()).assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals("part:0:ab", opened)
            assertEquals(listOf("native", "ranking:week", "ranking:month", "explore:0", "part:0:ab"), calls.toList())
        }
    }

    @Test fun disabledSourceDoesNotSendRequestsAndOffersManagement() {
        mount(enabled = false)
        awaitText("该漫画的书源已停用")
        compose.onNodeWithText("管理书源").assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertTrue(calls.isEmpty()); assertEquals(1, manageCount) }
    }

    @Test fun loginRequiredKeepsTheRealChartDirectoryAndDoesNotAutomaticallySignIn() {
        mount(login = true)
        awaitText("该源需要登录：请在书源管理中登录")
        compose.onNode(hasAnyAncestor(hasTestTag("discover_dimension_tabs")) and hasText("榜单")).assertExists()
        compose.onNodeWithText("管理书源").assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf("native"), calls.toList()); assertEquals(1, manageCount) }
    }
}
