package com.example.ui.shelf

import androidx.activity.ComponentActivity
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.CoverTarget
import com.example.data.DEFAULT_CATEGORY
import com.example.data.PreferencesManager
import com.example.data.favorite.FavoriteEntity
import com.example.data.favorite.FavoriteItem
import com.example.i18n.tr
import com.example.ui.HomeScreen
import com.example.ui.components.clearCoverFlights
import com.example.ui.cover.BookCoverEditor
import com.example.ui.cover.CoverSource
import com.example.ui.cover.LocalBookCoverEditor
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.LocalWenkuReduceMotion
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercise the actual HomeScreen actions. Intercept only the handoff to the shared editor. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h1400dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShelfCustomCoverEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val chapters = List(2) { index ->
        Book(id = 11 + index, title = "云海 · 第" + (index + 1) + "话", filePath = "",
            contentType = "COMIC", sourceId = "fixture", comicId = "work", comicChapterIndex = index,
            comicWorkTitle = "云海", addedTime = index.toLong(), lastReadTime = index.toLong())
    }
    private val favorite = FavoriteItem(FavoriteEntity("fixture", "work", "远方"))
    private var locked by mutableStateOf(false)
    private val edits = mutableListOf<CoverTarget>()
    private val openedFavorites = mutableListOf<FavoriteItem>()

    @After fun cleanup() = clearCoverFlights(null)

    private fun frame(ms: Long = 650) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun home(books: List<Book>, favorites: List<FavoriteItem> = emptyList(), archive: Boolean = false) {
        PreferencesManager(compose.activity).apply {
            shelfUses3dView = archive
            favoritesUse3dView = archive
            shelfDragHintShown = 3
        }
        val today = MutableStateFlow(0L)
        val days = MutableStateFlow(0)
        val editor = object : BookCoverEditor {
            override fun canOpen(target: CoverTarget) = true
            override fun open(target: CoverTarget, source: CoverSource?) {
                assertNull(source)
                edits.add(target)
            }
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(
                LocalReduceMotion provides true, LocalWenkuReduceMotion provides true,
                LocalBookCoverEditor provides editor,
            ) {
                MaterialTheme {
                    HomeScreen(
                        books = books, categories = listOf(CategoryEntity(1, DEFAULT_CATEGORY, locked)),
                        onBookClick = { fail("Opened the reader instead of the cover sheet") },
                        onImportClick = {}, onAddCategory = {}, onSettingsClick = {},
                        onNavigateToShelf = {}, onNavigateToStats = {}, todayReadSecondsFlow = today,
                        streakDaysFlow = days, onDeleteBook = {}, onMoveBook = { _, _ -> },
                        favoriteItems = favorites, onOpenFavorite = { openedFavorites.add(it) },
                        privacyModeEnabled = true, favoritesProtected = locked,
                        protectedCategoryNames = if (locked) setOf(DEFAULT_CATEGORY) else emptySet(),
                    )
                }
            }
        }
        frame(1700)
    }

    private fun gridCard(title: String) = compose.onNode(
        hasContentDescription(title) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)
    )

    private fun select(title: String) {
        // The floating dialog has its own Compose root. Wait for that root to detach
        // before invoking the shelf's accessibility action on the next task/frame.
        val card = gridCard(title)
        val more = compose.onNodeWithContentDescription(tr("更多"))
        compose.waitUntil(4000) {
            frame(32)
            !com.example.ui.wenku.WenkuSheetRegistry.anyOpen && card.isDisplayed()
        }
        card.performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
        compose.waitUntil(4000) {
            frame(32)
            more.isDisplayed()
        }
    }

    private fun tap(text: String) {
        val node = if (text == "更多") compose.onNodeWithContentDescription(tr(text))
            else compose.onNodeWithText(tr(text))
        node.assertIsDisplayed().performClick()
        frame()
    }

    private fun assertWork() {
        val book = (edits.last() as CoverTarget.Shelf).book
        assertEquals("work", book.comicId)
        assertEquals(2, book.totalChapters)
        assertEquals(11, book.id)
    }

    @Test fun oneWorkCanEditViaChaptersOrMoreButTwoCardsCannot() {
        home(chapters + Book(id = 42, title = "旅途", filePath = ""))
        gridCard("云海").performClick()
        frame()
        compose.onNodeWithContentDescription(tr("更换封面")).performClick()
        frame()
        assertWork()
        select("云海")
        tap("更多")
        tap("更换封面")
        assertWork()
        assertEquals(2, edits.size)
        select("云海")
        tap("全选")
        tap("更多")
        compose.onNodeWithText(tr("标记为已读完")).assertExists()
        compose.onNodeWithText(tr("更换封面")).assertDoesNotExist()
    }

    @Test fun favoriteBarStaysScopedAndRelockDismissesTheEditorEntry() {
        home(emptyList(), listOf(favorite))
        select("远方")
        for (label in listOf("移动", "分享", "取消喜欢", "更多")) compose.onNodeWithText(tr(label)).assertExists()
        compose.onNodeWithText(tr("打开")).assertDoesNotExist()
        compose.onNodeWithText(tr("删除下载")).assertDoesNotExist()
        tap("更多")
        tap("打开")
        assertEquals(listOf(favorite), openedFavorites)
        select("远方")
        tap("更多")
        tap("更换封面")
        assertEquals(CoverTarget.Favorite(favorite.favorite), edits.single())
        select("远方")
        tap("更多")
        compose.onNodeWithText(tr("更换封面")).assertExists()
        compose.runOnIdle { locked = true }
        frame()
        compose.onNodeWithText(tr("更换封面")).assertDoesNotExist()
        gridCard("远方").assertDoesNotExist()
        assertEquals(1, edits.size)
    }

    @Test fun archiveFavoriteDoesNotUseTheSyntheticNegativeBookIdForEditing() {
        home(emptyList(), listOf(favorite), archive = true)
        compose.onAllNodesWithContentDescription("管理").onLast().performClick()
        frame()
        tap("更多")
        tap("更换封面")
        assertEquals(CoverTarget.Favorite(favorite.favorite), edits.single())
        assertTrue(openedFavorites.isEmpty())
    }

    @Test fun archiveFocusedWorkManageAndMoreTargetTheWholeWork() {
        home(chapters, archive = true)
        compose.onAllNodesWithContentDescription("管理").onLast().performClick()
        frame()
        tap("更多")
        tap("更换封面")
        assertWork()
        assertEquals(1, edits.size)
    }
}
