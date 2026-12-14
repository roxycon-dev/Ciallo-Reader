package com.example.discover

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.source.ComicInfo
import com.example.source.SearchBook
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.WenkuPlaneDrag
import com.example.ui.wenku.WenkuPlaneTabSwitcher
import com.example.ui.wenku.rememberWenkuPlaneDrag
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicInteger

/** Real screen and query state, a local fixture with no network, accounts or external artwork. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
class DiscoverNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val calls = AtomicInteger()
    private val target = mutableIntStateOf(0)
    private lateinit var drag: WenkuPlaneDrag<Int>
    private lateinit var store: DiscoverStore
    private var opened = 0
    private var followed = 0

    private fun mount(page: Int) {
        target.intValue = page
        val manager = SourceManager()
        store = DiscoverStore(compose.activity)
        store.prefs.edit().clear().putString("layout", "LIST").putBoolean("cache", false).apply()
        val source = object : DiscoverUiTest.FixtureSource("local-rail") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                calls.incrementAndGet()
                return SourceResult.Success(DiscoverPage((1..12).map { i ->
                    DiscoverEntry(
                        SearchBook("item-$i", id, "纸鸢计划 $i", "风筝社",
                            comicInfo = ComicInfo(status = "ongoing")),
                        updatedAt = System.currentTimeMillis() - i * 60_000, rank = i,
                    )
                }))
            }
        }
        runBlocking { manager.registerSource(source) }
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                    drag = rememberWenkuPlaneDrag(listOf(0, 1))
                    WenkuPlaneTabSwitcher(target.intValue, Modifier.fillMaxSize(),
                        direction = { a, b -> b - a }, drag = drag) { index ->
                        if (index == 0) Spacer(Modifier.fillMaxSize())
                        else DiscoverScreen(manager, emptyList(), emptySet(), { _, _ -> followed++ },
                            { opened++ }, {}, {})
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun waitForCard() {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("纸鸢计划 1", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    @Test fun coldDockPreviewDoesNotRequestBooksOrPersistPreferencesUntilCommit() {
        mount(0)
        compose.runOnIdle { drag.move(.55f, 1) }
        compose.runOnIdle {
            assertEquals(0, calls.get())
            assertFalse(store.prefs.contains("last_dimension"))
            drag.release(0f)
        }
        compose.runOnIdle {
            assertEquals(0, calls.get())
            drag.move(.8f, 1)
            drag.release(.5f)
            target.intValue = 1
        }
        waitForCard()
        compose.runOnIdle {
            assertTrue(calls.get() > 0)
            assertEquals("UPDATES", store.string("last_dimension", ""))
        }
    }

    @Test fun partitionSwipeDefersNovelPreferencesAndCancellationKeepsTheComicResults() {
        mount(1)
        waitForCard()
        val novel = DiscoverStore(compose.activity, DiscoverPartition.NOVEL)
        novel.prefs.edit().clear().apply()
        val header = compose.onNodeWithTag("discover_partition")
        val group = hasAnyAncestor(hasTestTag("discover_partition"))
        val before = calls.get()
        fun hold() = header.performTouchInput {
            down(Offset(width * .82f, centerY))
            moveTo(Offset(width * .31f, centerY))
        }
        hold()
        compose.runOnIdle {
            assertFalse(novel.prefs.contains("last_dimension"))
            assertEquals(before, calls.get())
        }
        header.performTouchInput { cancel() }
        compose.onNode(group and hasText("漫画")).assertIsSelected()
        compose.runOnIdle { assertFalse(novel.prefs.contains("last_dimension")) }
        hold()
        header.performTouchInput { up() }
        compose.onNode(group and hasText("小说")).assertIsSelected()
        compose.runOnIdle { assertEquals("UPDATES", novel.string("last_dimension", "")) }
        header.performTouchInput {
            down(Offset(width * .17f, centerY))
            moveTo(Offset(width * .70f, centerY))
            up()
        }
        compose.onNode(group and hasText("漫画")).assertIsSelected()
        waitForCard()
        compose.runOnIdle {
            assertEquals(before, calls.get())
            assertEquals(0, opened)
            assertEquals(0, followed)
        }
    }

    // PaperCrystal.Panel is an Outline.Generic squircle: physical hits on its
    // clipped children require Skia Path.op, like DiscoverUiTest's touch tests.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun cardSwipeChangesDimensionOnlyOnceAndNeverOpensFollowsOrBlocks() {
        mount(1)
        waitForCard()
        val rail = hasAnyAncestor(hasTestTag("discover_dimension_tabs"))
        compose.onNode(rail and hasText("推荐")).assertIsSelected()
        val width = compose.onNodeWithTag("discover_content").fetchSemanticsNode().boundsInRoot.width
        fun firstTitle() = compose.onAllNodesWithText("纸鸢计划 1", useUnmergedTree = true).onLast()
        val before = calls.get()
        firstTitle().performTouchInput { down(center); moveBy(Offset(-width * .44f, 0f)) }
        compose.runOnIdle {
            assertEquals(before, calls.get())
            assertEquals(0, opened)
        }
        firstTitle().performTouchInput { up() }
        waitForCard()
        compose.onNode(rail and hasText("更新")).assertIsSelected()
        firstTitle().performTouchInput {
            down(center); moveBy(Offset(-width * .48f, 0f)); cancel()
        }
        compose.onNode(rail and hasText("更新")).assertIsSelected()
        firstTitle().performTouchInput {
            down(center); moveBy(Offset(-width * .48f, 0f)); up()
        }
        waitForCard()
        compose.onNode(rail and hasText("榜单")).assertIsSelected()
        compose.runOnIdle {
            assertEquals("RANKING", store.string("last_dimension", ""))
            assertEquals(0, opened)
            assertEquals(0, followed)
            assertTrue(store.selection("blocked").isEmpty())
        }
        // The heading can still be present on an outgoing row while its replacement
        // loads. Wait for the actual ranking card, then hit both the card and its title.
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription("刷新发现") and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
        val card = compose.onNode(hasText("纸鸢计划 1") and hasClickAction()).assertIsDisplayed()
        val cardInfo = card.printToString()
        card.performTouchInput { click() }
        compose.runOnIdle { assertEquals("Tap on card: $cardInfo; followed=$followed", 1, opened) }
        val title = firstTitle().assertIsDisplayed()
        val titleInfo = title.printToString()
        title.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals("Tap on title: $titleInfo; followed=$followed", 2, opened)
            assertEquals(0, followed)
        }
    }
}
