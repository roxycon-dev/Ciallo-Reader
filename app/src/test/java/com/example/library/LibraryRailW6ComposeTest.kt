@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.library

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.SearchBook
import com.example.ui.adaptive.AdaptiveWorkspace
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuPaneVisible
import com.example.ui.wenku.LocalWenkuReduceMotion
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalRoborazziApi::class)
class LibraryRailW6ComposeTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(name: String) {
        val file = File("build/reports/library-rail-w6/$name.png").apply { parentFile?.mkdirs() }
        compose.onRoot().captureRoboImage(file.absolutePath,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val bitmap = requireNotNull(BitmapFactory.decodeFile(file.absolutePath))
        try {
            assertTrue(bitmap.width >= 300 && bitmap.height > 0)
            val paper = bitmap.getPixel(0, 0)
            assertTrue((0 until bitmap.height step 3).any { y ->
                (0 until bitmap.width step 3).any { x -> bitmap.getPixel(x, y) != paper }
            })
        } finally { bitmap.recycle() }
    }

    private fun group(id: String, n: Int, loading: Boolean = false, error: String? = null) =
        LibraryUiState.AggregateGroup(id, "馆藏$id", List(n) { SearchBook("$it", id, "$id · $it", "") }, error, loading)

    @Test fun firstKeyClearSourceAndOpticalScanDoNotDisplaceTheInputOrSubmit() {
        var query by mutableStateOf("")
        var focused by mutableStateOf(false)
        var open by mutableStateOf(false)
        var searching by mutableStateOf(false)
        val submitted = mutableListOf<String>()
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(20.dp)) {
                        UnifiedSearchField(query, { query = it }, { submitted += query; searching = true },
                            { focused = it }, { open = !open }, if (open) "A very long source" else "全部漫画",
                            open, Modifier.fillMaxWidth(), focused, searching)
                        AggregateLiveSourceRail(
                            listOf(group("A", 13, true), group("B", 0, true), group("C", 0, error = "timeout")),
                            0, {},
                        )
                    }
                }
            }
        }
        val field = compose.onNodeWithTag("library_query")
        val submit = compose.onNodeWithTag("library_submit")
        val initial = field.fetchSemanticsNode().boundsInRoot
        val button = submit.fetchSemanticsNode().boundsInRoot
        field.performClick().performTextInput("x")
        compose.onNodeWithTag("library_clear", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(initial, field.fetchSemanticsNode().boundsInRoot)
        field.performImeAction()
        compose.runOnIdle { assertEquals(listOf("x"), submitted) }
        submit.assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
        assertEquals(button, submit.fetchSemanticsNode().boundsInRoot)
        capture("01-scan")
        compose.runOnIdle { searching = false }
        compose.onNodeWithTag("library_source").performClick()
        assertEquals(initial, field.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("library_clear", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertTrue(query.isEmpty()) }
        field.performClick().performTextInput("second")
        submit.performClick()
        compose.runOnIdle { assertEquals(listOf("x", "second"), submitted) }
        assertEquals(button, submit.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun historyLongPressDeleteKeepsRemainingChipsUsableAndReflowsToTheFirstSlot() {
        var history by mutableStateOf(listOf("alpha", "beta", "gamma"))
        val picked = mutableListOf<String>()
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        SearchHistoryPanel(history, onPick = { picked += it }, onDelete = { history = history - it },
                            onClearAll = { history = emptyList() })
                    }
                }
            }
        }
        val first = compose.onNodeWithText("alpha")
        val second = compose.onNodeWithText("beta")
        second.performClick()
        first.performTouchInput { longClick() }
        val delete = compose.onAllNodesWithContentDescription(tr("删除"))
        delete.assertCountEquals(3)
        capture("02-history-edit")
        val previous = second.fetchSemanticsNode().boundsInRoot.left
        val trace = mutableListOf<Float>()
        compose.mainClock.autoAdvance = false
        try {
            delete[0].performClick()
            repeat(8) {
                compose.mainClock.advanceTimeBy(32)
                trace += second.fetchSemanticsNode().boundsInRoot.left
            }
            compose.mainClock.advanceTimeBy(500)
        } finally { compose.mainClock.autoAdvance = true }
        val after = second.fetchSemanticsNode().boundsInRoot.left
        assertTrue("Missing history motion: $previous, $trace, $after",
            trace.any { it > after + 2 && it < previous - 2 })
        compose.onNodeWithText("alpha").assertDoesNotExist()
        compose.onNodeWithText("beta").assertIsDisplayed()
        delete.assertCountEquals(2)
        compose.runOnIdle {
            assertEquals(listOf("beta", "gamma"), history)
            assertEquals(listOf("beta"), picked)
        }
        assertTrue(second.fetchSemanticsNode().boundsInRoot.left < 50f)
        capture("03-history-deleted")
    }

    @Test fun railJumpSurvivesLateSourcePromotionHeaderChangesAndExpansion() {
        val state = LazyStaggeredGridState()
        val expanded = mutableStateMapOf<String, Boolean>()
        var groups by mutableStateOf(listOf(group("A", 10), group("B", 0, true), group("C", 14)))
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    Surface(Modifier.fillMaxSize()) {
                        AggregateResultsPane(
                            results = LibraryUiState.AggregateResults(groups, groups.any { it.loading }),
                            state = state, expandedGroups = expanded, query = "synthetic",
                            keywordPreviewCount = 1, split = false, novels = false, extraBottomPadding = 0.dp,
                            modifier = Modifier.fillMaxSize(),
                            preview = {
                                item(key = "preview", span = StaggeredGridItemSpan.FullLine) {
                                    Text("preview", Modifier.fillMaxWidth().height(36.dp))
                                }
                            },
                            fullSpan = { false },
                            card = { _, book, _ ->
                                Text(book.title, Modifier.fillMaxWidth().height(115.dp)
                                    .background(MaterialTheme.colorScheme.primaryContainer))
                            },
                            emptyContent = {},
                        )
                    }
                }
            }
        }
        val anchor = compose.onNodeWithTag("aggregate_source_B")
        compose.onNodeWithTag("aggregate_expand_A").performClick()
        compose.runOnIdle { assertEquals(true, expanded["A"]) }
        compose.onNodeWithText("A · 8").assertIsDisplayed()
        anchor.performClick()
        anchor.assertIsSelected()
        compose.onNodeWithTag("aggregate_header_B").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(12, state.firstVisibleItemIndex)
            groups = listOf(group("B", 5), group("A", 10), group("C", 14))
        }
        anchor.assertIsSelected()
        compose.onNodeWithTag("aggregate_header_B").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, state.firstVisibleItemIndex) }
        capture("04-aggregate-hit")
        compose.onNodeWithTag("aggregate_grid").performScrollToIndex(7)
        compose.onNodeWithTag("aggregate_source_A").assertIsSelected()
        compose.onNodeWithTag("aggregate_source_C").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("aggregate_header_C").assertIsDisplayed()
    }

    @Test fun horizontalTrackRevealsTheActiveRtlSourceAndAnnouncesAnEmptyOrFailedGroup() {
        var active by mutableIntStateOf(0)
        val groups = List(7) { i -> group("ID$i", if (i == 6) 0 else 2, error = if (i == 6) "timeout" else null) }
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalWenkuReduceMotion provides true,
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    LocalDensity provides Density(1f, 1.5f),
                ) {
                    Surface(Modifier.width(320.dp)) {
                        Column {
                            AggregateLiveSourceRail(groups, active, { id -> active = groups.indexOfFirst { it.sourceId == id } })
                        }
                    }
                }
            }
        }
        compose.runOnIdle { active = 6 }
        compose.onNodeWithTag("aggregate_source_ID6").assertIsSelected().assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, tr("链接超时")))
        capture("05-large-rtl")
    }

    @Test fun comicSkeletonHasTwoLanesAndNovelSkeletonHasNone() {
        var novels by mutableStateOf(false)
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { LibrarySearchSkeleton(aggregate = true, novels = novels) }
            }
        }
        val left = compose.onNodeWithTag("aggregate_cover_skeleton_0").fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithTag("aggregate_cover_skeleton_1").fetchSemanticsNode().boundsInRoot
        assertTrue(left.right < right.left)
        assertEquals(left.top, right.top, 1f)
        assertEquals(STAGGER_RATIO_PALETTE[0], left.width / left.height, .01f)
        capture("06-aggregate-skeleton")
        compose.runOnIdle { novels = true }
        compose.onNodeWithTag("aggregate_cover_skeleton_0").assertDoesNotExist()
        compose.onNodeWithTag("library_aggregate_skeleton").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w1040dp-h560dp-land-mdpi")
    fun splitResizeAndPaneReturnKeepTheInputAndCancelARepeatedSearchFlight() {
        val state = LazyStaggeredGridState()
        val expanded = mutableStateMapOf<String, Boolean>()
        val results = listOf("A", "B", "C", "D", "E").map { group(it, 10) }
        var groups by mutableStateOf(results)
        var wide by mutableStateOf(true)
        var visible by mutableStateOf(true)
        var revision by mutableIntStateOf(0)
        var focused by mutableStateOf(false)
        var query by mutableStateOf("")
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalWenkuPaneVisible provides visible) {
                    Box(Modifier.fillMaxSize()) {
                        AdaptiveWorkspace(
                            modifier = Modifier.width(if (wide) 1040.dp else 540.dp).fillMaxHeight(),
                            splitAt = 840.dp, sidebarWidth = 340.dp, landscapeOnly = true,
                            controls = { split ->
                                Column {
                                    UnifiedSearchField(query, { query = it }, {
                                        revision++
                                        state.requestScrollToItem(0)
                                    }, { focused = it }, {}, "全部漫画", false,
                                        Modifier.fillMaxWidth(), focused, groups.any { it.loading }, split)
                                    if (split) AggregateSidebarSources(
                                        groups, state, expanded.toMap(), 0,
                                        aggregateTabletColumns(684.dp, novels = false, tablet = true),
                                        onRetry = { error("No failed source in this fixture") },
                                    )
                                }
                            },
                        ) { split ->
                            AggregateResultsPane(
                                results = LibraryUiState.AggregateResults(groups, groups.any { it.loading }),
                                state = state, expandedGroups = expanded, query = "晚风",
                                keywordPreviewCount = 0, split = split, novels = false,
                                extraBottomPadding = 0.dp, modifier = Modifier.fillMaxSize(),
                                preview = {}, fullSpan = { false }, emptyContent = {},
                                card = { _, book, _ ->
                                    Text(book.title, Modifier.fillMaxWidth().height(132.dp))
                                },
                                searchRevision = revision,
                            )
                        }
                    }
                }
            }
        }
        val field = compose.onNodeWithTag("library_query")
        val rail = compose.onNodeWithTag("aggregate_live_rail")
        val vertical = compose.onNodeWithTag("aggregate_vertical_sources")
        rail.assertDoesNotExist()
        val sidebar = vertical.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val resultsPane = compose.onNodeWithTag("aggregate_grid").fetchSemanticsNode().boundsInRoot
        val aBounds = compose.onNodeWithTag("aggregate_vertical_source_A").fetchSemanticsNode().boundsInRoot
        val bBounds = compose.onNodeWithTag("aggregate_vertical_source_B").fetchSemanticsNode().boundsInRoot
        assertEquals(16f, sidebar.left, 1f)
        assertEquals(324f, sidebar.right, 1f)
        assertEquals(356f, resultsPane.left, 1f)
        assertTrue(sidebar.right <= resultsPane.left)
        assertEquals(aBounds.left, bBounds.left, 1f)
        assertTrue(aBounds.bottom <= bBounds.top)
        assertTrue(sidebar.top >= field.fetchSemanticsNode().boundsInRoot.bottom)
        field.performClick().performTextInput("晚风")
        compose.runOnIdle { wide = false }
        vertical.assertDoesNotExist()
        assertEquals(16f, rail.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.left, 1f)
        field.assertIsFocused().assertTextContains("晚风")
        compose.runOnIdle { wide = true }
        field.assertIsFocused().performImeAction()
        field.assertIsNotFocused()
        compose.onNodeWithTag("aggregate_vertical_source_B").performClick().assertIsSelected()
        compose.onNodeWithTag("aggregate_header_B").assertIsDisplayed()
        val restored = state.firstVisibleItemIndex
        compose.runOnIdle { visible = false }
        compose.runOnIdle { visible = true }
        compose.onNodeWithTag("aggregate_vertical_source_B").assertIsSelected()
        assertEquals(restored, state.firstVisibleItemIndex)
        capture("07-landscape")
        // Compact mode retains the animated source jump; desktop uses an immediate selection.
        compose.runOnIdle { wide = false }
        rail.assertIsDisplayed()
        compose.onNodeWithTag("aggregate_source_B").assertIsSelected()
        compose.onNodeWithTag("aggregate_header_B").assertIsDisplayed()
        compose.runOnIdle { wide = true }
        compose.onNodeWithTag("aggregate_vertical_source_B").assertIsSelected()
        compose.onNodeWithTag("aggregate_header_B").assertIsDisplayed()
        compose.runOnIdle { wide = false }
        compose.onNodeWithTag("aggregate_source_B").assertIsSelected()
        field.performClick()
        // The semantics scroll animates in the horizontal rail. Pause only after
        // E is reachable, so the controlled clock measures the grid flight itself.
        val destination = compose.onNodeWithTag("aggregate_source_E").performScrollTo().assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        try {
            destination.performClick()
            compose.mainClock.advanceTimeBy(48)
            assertTrue("No flight was launched", state.isScrollInProgress || state.firstVisibleItemIndex > restored)
            // The submitted text is identical. The old target must not re-pin during the new run.
            field.performImeAction()
            compose.runOnUiThread { groups = results.map { group(it.sourceId, 0, true) } }
            compose.mainClock.advanceTimeBy(64)
            compose.runOnUiThread { groups = results }
            compose.mainClock.advanceTimeBy(800)
        } finally { compose.mainClock.autoAdvance = true }
        compose.onNodeWithTag("aggregate_source_A").assertIsSelected()
        compose.runOnIdle {
            assertEquals(2, revision)
            assertEquals(0, state.firstVisibleItemIndex)
            assertEquals(0, state.firstVisibleItemScrollOffset)
        }
    }

    @Test fun expansionMovesTheFollowingHeaderThroughIntermediateFrames() {
        val state = LazyStaggeredGridState()
        val expanded = mutableStateMapOf<String, Boolean>()
        val groups = listOf(group("A", 10), group("B", 4))
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    AggregateResultsPane(
                        results = LibraryUiState.AggregateResults(groups, false), state = state,
                        expandedGroups = expanded, query = "synthetic", keywordPreviewCount = 0,
                        split = false, novels = false, extraBottomPadding = 0.dp,
                        modifier = Modifier.fillMaxSize(), preview = {}, fullSpan = { false },
                        card = { _, book, _ ->
                            Text(book.title, Modifier.fillMaxWidth().height(72.dp)
                                .background(MaterialTheme.colorScheme.primaryContainer))
                        },
                        emptyContent = {},
                    )
                }
            }
        }
        val header = compose.onNodeWithTag("aggregate_header_B")
        val before = header.fetchSemanticsNode().boundsInRoot.top
        compose.mainClock.autoAdvance = false
        val trace = mutableListOf<Float>()
        try {
            compose.onNodeWithTag("aggregate_expand_A").performClick()
            repeat(9) {
                compose.mainClock.advanceTimeBy(32)
                trace += header.fetchSemanticsNode().boundsInRoot.top
            }
            compose.mainClock.advanceTimeBy(500)
        } finally { compose.mainClock.autoAdvance = true }
        val after = header.fetchSemanticsNode().boundsInRoot.top
        assertTrue("Expected the extra two rows to push the next group down", after > before + 80)
        assertTrue("Missing in-between placements: $before, $trace, $after",
            trace.any { it > before + 1 && it < after - 1 })
        assertTrue("Unexpected reversal: $trace", trace.zipWithNext().all { (a, b) -> b + 1 >= a })
    }


    @Test fun verticalRailOnlyOffersRetryForTheFailedGroupAtItsOwnEntry() {
        var retry: String? = null
        val groups = listOf(group("ok", 1), group("working", 0, true),
            group("failed", 0).copy(error = "offline fixture"))
        compose.setContent {
            MyApplicationTheme {
                val grid = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState()
                Box(Modifier.width(340.dp)) {
                    AggregateSidebarSources(groups, grid, emptyMap(), 0, 4, onRetry = { retry = it })
                }
            }
        }
        compose.onNodeWithTag("aggregate_retry_ok").assertDoesNotExist()
        compose.onNodeWithTag("aggregate_retry_working").assertDoesNotExist()
        compose.onNodeWithTag("aggregate_retry_failed").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.runOnIdle { assertEquals("failed", retry) }
    }
}
