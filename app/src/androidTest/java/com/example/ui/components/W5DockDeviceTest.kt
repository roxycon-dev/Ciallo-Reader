package com.example.ui.components

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.discover.*
import com.example.i18n.tr
import com.example.source.*
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.*
import com.kashif_e.backdrop.backdrops.layerBackdrop
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Hardware path, including the actual strip backdrop. Nothing from the reader's stores is mounted. */
@RunWith(AndroidJUnit4::class)
class W5DockDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun heldCutCrossesDetentsCancelsAndThenCommitsOnce() {
        val tabs = listOf(
            AppTabItem("书库", Icons.Outlined.Search, wenkuSymbol = WenkuSymbol.Search),
            AppTabItem("发现", Icons.Outlined.Explore, wenkuSymbol = WenkuSymbol.Discover),
            AppTabItem("书架", Icons.Outlined.BookmarkBorder, wenkuSymbol = WenkuSymbol.Shelf),
            AppTabItem("统计", Icons.Outlined.BarChart, wenkuSymbol = WenkuSymbol.ChartBar),
            AppTabItem("设置", Icons.Outlined.Settings, wenkuSymbol = WenkuSymbol.Settings),
        )
        val colors = listOf(Color(0xfff5bf99), Color(0xff71b7d9), Color(0xffffd479),
            Color(0xff65c4ba), Color(0xffc7b0ed))
        val commits = mutableListOf<Int>()
        var selected by mutableIntStateOf(0)
        val drawing = androidx.test.platform.graphics.HardwareRendererCompat.isDrawingEnabled()
        androidx.test.platform.graphics.HardwareRendererCompat.setDrawingEnabled(true)
        try {
            compose.setContent {
                MyApplicationTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH,
                        LocalReduceMotion provides false, LocalWenkuReduceMotion provides false,
                        LocalWenkuHighContrast provides false, LocalWenkuBlurEnabled provides true,
                        LocalHapticsEnabled provides false) {
                        val drag = rememberWenkuPlaneDrag(tabs.indices.toList())
                        val glass = rememberHomeDockBackdrop(false, 0, 0.dp, null)
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                            Box(Modifier.fillMaxSize().testTag("w5-synthetic")) {
                                Box(Modifier.fillMaxSize().then(if (glass == null) Modifier
                                    else Modifier.layerBackdrop(glass.scene).graphicsLayer { })) {
                                    WenkuPlaneTabSwitcher(selected, Modifier.fillMaxSize(),
                                        direction = { a, b -> b - a }, drag = drag) { page ->
                                        Box(Modifier.fillMaxSize().background(colors[page]).drawBehind {
                                            for (i in 0..24) {
                                                val x = size.width * i / 24f
                                                drawLine(Color.White.copy(alpha = .55f),
                                                    Offset(x, size.height * .8f), Offset(x + size.height * .2f, size.height),
                                                    strokeWidth = 4.dp.toPx())
                                            }
                                        }) {
                                            Text("0${page + 1}   ${tabs[page].label}", Modifier.padding(24.dp),
                                                style = MaterialTheme.typography.headlineMedium)
                                        }
                                    }
                                }
                                AppBottomTabBar(tabs, selected, { selected = it; commits += it },
                                    Modifier.align(Alignment.BottomCenter), backdrop = glass?.sample, planeDrag = drag)
                            }
                        }
                    }
                }
            }
            val bar = compose.onNodeWithTag("app_tab_bar_surface")
            val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "w5").apply { mkdirs() }
            fun frame(name: String, fraction: Float?) {
                compose.waitForIdle()
                val image = compose.onNodeWithTag("w5-synthetic").captureToImage().asAndroidBitmap()
                val cpu = requireNotNull(image.copy(Bitmap.Config.ARGB_8888, false))
                image.recycle()
                try {
                    File(dir, "dock-$name.png").outputStream().use { assertTrue(cpu.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    if (fraction != null) {
                        fun blueWidth(row: Float) = (0 until cpu.width).count { x ->
                            val c = cpu.getPixel(x, (cpu.height * row).toInt())
                            android.graphics.Color.blue(c) > android.graphics.Color.red(c) + 30
                        }
                        assertEquals(name, cpu.width * fraction, blueWidth(.5f).toFloat(), cpu.width * .015f)
                        if (fraction > 0f) assertTrue("Not a slanted cut", blueWidth(.25f) > blueWidth(.60f) + 10)
                    }
                } finally { cpu.recycle() }
            }
            bar.performTouchInput { down(Offset(width * .1f, centerY)); moveTo(Offset(width * .2f, centerY)) }
            frame("half", .5f)
            bar.performTouchInput { moveTo(Offset(width * .55f, centerY)) }
            frame("cross", .25f)
            compose.runOnIdle { assertTrue(commits.isEmpty()); assertEquals(0, selected) }
            bar.performTouchInput { cancel() }
            frame("cancel", 0f)
            compose.runOnIdle { assertTrue(commits.isEmpty()); assertEquals(0, selected) }
            bar.performTouchInput { down(Offset(width * .1f, centerY)); moveTo(Offset(width * .9f, centerY)); up() }
            frame("land", null)
            compose.runOnIdle { assertEquals(listOf(4), commits); assertEquals(4, selected) }
        } finally {
            androidx.test.platform.graphics.HardwareRendererCompat.setDrawingEnabled(drawing)
        }
    }

    @Test fun horizontalTravelOverRealDiscoverCardsDoesNotSwallowTheNextTap() {
        // Isolate both preference and disk-cache names from the app under test.
        val base = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val fixture = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("w5_device_fixture_$name", mode)
            override fun getCacheDir(): File = File(base.cacheDir, "w5/fixture").apply { mkdirs() }
        }
        val store = DiscoverStore(fixture)
        store.prefs.edit().clear().putString("layout", "LIST").putBoolean("cache", false).apply()
        val calls = AtomicInteger()
        val source = object : ComicSource {
            override val id = "local-rail"
            override val name = "本地测试"
            override val capabilities = SourceCapabilities(supportComic = true)
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                calls.incrementAndGet()
                return SourceResult.Success(DiscoverPage((1..12).map { i ->
                    DiscoverEntry(SearchBook("item-$i", id, "纸鸢计划 $i", "风筝社",
                        comicInfo = ComicInfo(status = "ongoing")),
                        updatedAt = System.currentTimeMillis() - i * 60_000, rank = i)
                }))
            }
            override suspend fun search(keyword: String) = SourceResult.Success(emptyList<SearchBook>())
            override suspend fun getDetail(bookId: String) = SourceResult.Success(SearchBook(bookId, id, "测试", ""))
            override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
                SourceResult.Error(SourceException.ParseError("测试"))
            override suspend fun login(credential: LoginCredential) = SourceResult.Success(false)
            override suspend fun logout() = Unit
            override suspend fun isLoggedIn() = false
            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<ComicChapter>())
            override suspend fun getChapterImages(chapterId: String) = SourceResult.Success(emptyList<String>())
        }
        val manager = SourceManager()
        runBlocking { manager.registerSource(source) }
        var opened = 0
        var followed = 0
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalContext provides fixture, LocalRenderQuality provides RenderQuality.MID,
                    LocalHapticsEnabled provides false) {
                    val drag = rememberWenkuPlaneDrag(listOf(0, 1))
                    WenkuPlaneTabSwitcher(1, Modifier.fillMaxSize(), direction = { a, b -> b - a }, drag = drag) { index ->
                        if (index == 0) Spacer(Modifier.fillMaxSize())
                        else DiscoverScreen(manager, emptyList(), emptySet(), { _, _ -> followed++ },
                            { opened++ }, {}, {})
                    }
                }
            }
        }
        val rail = hasAnyAncestor(hasTestTag("discover_dimension_tabs"))
        fun title() = compose.onAllNodesWithText("纸鸢计划 1", useUnmergedTree = true).onLast().assertIsDisplayed()
        fun verify(dimension: String) {
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("纸鸢计划 1") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodes(hasContentDescription(tr("刷新发现")) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(rail and hasText(tr(dimension))).assertIsSelected()
        }
        verify("推荐")
        val width = compose.onNodeWithTag("discover_content").fetchSemanticsNode().boundsInRoot.width
        val before = calls.get()
        title().performTouchInput { down(center); moveBy(Offset(-width * .44f, 0f)) }
        compose.runOnIdle { assertEquals(before, calls.get()); assertEquals(0, opened) }
        title().performTouchInput { up() }
        verify("更新")
        title().performTouchInput { down(center); moveBy(Offset(-width * .48f, 0f)); cancel() }
        verify("更新")
        title().performTouchInput { down(center); moveBy(Offset(-width * .48f, 0f)); up() }
        verify("榜单")
        compose.runOnIdle {
            assertEquals("RANKING", store.string("last_dimension", ""))
            assertEquals(0, opened)
            assertEquals(0, followed)
            assertTrue(store.selection("blocked").isEmpty())
        }
        val card = compose.onNode(hasText("纸鸢计划 1") and hasClickAction()).assertIsDisplayed()
        card.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, opened) }
        title().performTouchInput { click() }
        compose.runOnIdle { assertEquals(2, opened); assertEquals(0, followed) }
    }
}
