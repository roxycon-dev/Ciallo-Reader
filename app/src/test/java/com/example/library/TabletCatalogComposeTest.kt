package com.example.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-mdpi")
class TabletCatalogComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun landscapeSearchKeepsWideInputAndSourceActionsBelow() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(332.dp)) {
                    var text by remember { mutableStateOf("") }
                    UnifiedSearchField(
                        text, { text = it }, {}, {}, {}, "Fixture source", false, split = true,
                        splitActions = { Text("Downloads", Modifier.testTag("fixture_downloads")) },
                    )
                }
            }
        }
        val input = compose.onNodeWithTag("library_query")
        val field = input.fetchSemanticsNode().boundsInRoot
        val down = compose.onNodeWithTag("fixture_downloads").fetchSemanticsNode().boundsInRoot
        assertTrue("input width: " + field.width, field.width >= 210f)
        assertTrue(down.top >= field.bottom)
        input.performClick().performTextInput("Test anthology")
        input.assertTextContains("Test anthology")
    }

    @Test @Config(qualifiers = "w800dp-h1280dp-mdpi")
    fun portraitWelcomeStacksEntryButtons() {
        compose.setContent { MaterialTheme { LibraryWelcomeScreen({}, {}, {}, true) } }
        val local = compose.onNodeWithTag("welcome_import_local_card").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val online = compose.onNodeWithTag("welcome_online_search_card").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(local.left, online.left, 1f)
        assertTrue(local.bottom < online.top)
    }

    @Test fun landscapeWelcomePutsImportAndOnlineToolsOnSeparateSides() {
        compose.setContent { MaterialTheme { LibraryWelcomeScreen({}, {}, {}, true) } }
        val local = compose.onNodeWithTag("welcome_import_local_card").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val online = compose.onNodeWithTag("welcome_online_search_card").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(local.right < online.left)
    }

    @Test @Config(qualifiers = "w393dp-h852dp-mdpi")
    fun compactWelcomeStaysOneColumn() {
        compose.setContent { MaterialTheme { LibraryWelcomeScreen({}, {}, {}, true) } }
        val local = compose.onNodeWithTag("welcome_import_local_card").fetchSemanticsNode().boundsInRoot
        val online = compose.onNodeWithTag("welcome_online_search_card").fetchSemanticsNode().boundsInRoot
        assertEquals(local.left, online.left, 1f)
        assertTrue(local.bottom < online.top)
    }

    @Test fun discoverSidebarWrapsAndSelectsStatus() {
        var picked: com.example.discover.SerialStatus? = null
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(284.dp)) {
                    var selected by remember { mutableStateOf(com.example.discover.SerialStatus.ALL) }
                    com.example.discover.DiscoverFilters(
                        tabs = listOf("Fixture ranking" to true), onTab = {},
                        source = "Fixture aggregate", onSource = {}, selected = emptySet(),
                        onCategory = {}, onRemove = {}, onClear = {}, refreshing = false, onRefresh = {},
                        sorts = List(5) { "Fixture ranking " + it to (it == 0) }, onSort = {},
                        statuses = listOf(com.example.discover.SerialStatus.ALL, com.example.discover.SerialStatus.COMPLETED),
                        status = selected, sidebar = true, onStatus = { picked = it; selected = it },
                    )
                }
            }
        }
        val choices = compose.onNodeWithTag("discover_status_filters")
        choices.assertIsDisplayed()
        compose.onNodeWithText(com.example.discover.SerialStatus.COMPLETED.label).performClick()
        compose.runOnIdle { assertEquals(com.example.discover.SerialStatus.COMPLETED, picked) }
    }

    @Test fun filledRowsUseNetWidthAndIntegralPreviewCounts() {
        assertEquals(4, aggregateTabletColumns(800.dp, novels = false, tablet = true))
        assertEquals(5, aggregateTabletColumns(860.dp, novels = false, tablet = true))
        assertEquals(2, aggregateTabletColumns(848.dp, novels = true, tablet = true))
        for (columns in 3..7) assertEquals(0, aggregatePreviewCount(columns) % columns)
    }
}
