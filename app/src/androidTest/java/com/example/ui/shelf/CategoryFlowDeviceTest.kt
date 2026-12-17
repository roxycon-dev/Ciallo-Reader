package com.example.ui.shelf

import android.net.Uri
import android.os.Build
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.MainViewModel
import com.example.data.*
import com.example.i18n.LocalStrings
import com.example.i18n.tr
import com.example.source.SearchBook
import com.example.ui.HomeScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise the real Home/Room path with local fixtures; no online source or physical device. */
@RunWith(AndroidJUnit4::class)
class CategoryFlowDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComicReaderTestActivity>()

    private fun until(message: String, condition: () -> Boolean) {
        try {
            ui.waitUntil(20_000L) {
                ui.mainClock.advanceTimeBy(80)
                condition()
            }
        } catch (failure: ComposeTimeoutException) {
            throw AssertionError(message + "\n" + ui.onAllNodes(isRoot()).let { roots ->
                roots.fetchSemanticsNodes().indices.joinToString { roots[it].printToString().takeLast(3200) }
            }, failure)
        }
    }

    private fun ready(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        until("Missing $matcher") { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        ui.mainClock.advanceTimeBy(600)
        return ui.onNode(matcher).assertIsDisplayed()
    }

    private var groupIds = emptyList<Int>()

    private fun choice(id: Int): SemanticsNodeInteraction {
        val target = hasTestTag("category_choice_$id")
        val list = ready(hasTestTag("category_picker_rows"))
        if (!ui.onNode(target).isDisplayed()) {
            list.performScrollToIndex(groupIds.indexOf(id).also { require(it >= 0) })
            ui.mainClock.advanceTimeBy(600)
        }
        return ready(target)
    }

    private fun apply() {
        ready(hasTestTag("category_apply")).assertIsEnabled().performClick()
        until("Picker did not dismiss") { ui.onAllNodesWithTag("category_apply").fetchSemanticsNodes().isEmpty() }
        ui.mainClock.advanceTimeBy(500)
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun firstAddBothBoardsAndEditMixedShelfSelection() {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.MODEL.contains("sdk", true))
        val context = ui.activity.application
        val db = AppDatabase.getDatabase(context)
        val model = ui.runOnUiThread { ViewModelProvider(ui.activity)[MainViewModel::class.java] }
        val store = model.categoryUi.store
        val shelf = CategoryBoard.SHELF
        val fav = CategoryBoard.FAVORITES
        val stamp = UUID.randomUUID().toString().take(5)
        val first = File(context.cacheDir, "山海$stamp.txt").apply { writeText("第一章 海岸\n是日天晴。") }
        val second = File(context.cacheDir, "归舟$stamp.txt").apply { writeText("第一章 归途\n远方有小舟。") }
        val work = SearchBook("id-$stamp", "category-fixture", "晴昼$stamp", "测试")
        val previous = runBlocking {
            model.repository.ensureDefaultCategory()
            store.prefs(shelf) to store.prefs(fav)
        }
        val old3d = model.prefs.shelfUses3dView
        val oldFav3d = model.prefs.favoritesUse3dView
        val oldHint = model.prefs.shelfDragHintShown
        val groups = mutableListOf<Pair<CategoryBoard, CategoryItem>>()
        fun add(board: CategoryBoard, name: String) =
            runBlocking { store.create(board, name + stamp) }.also { groups += board to it }
        try {
            val a = add(shelf, "同行")
            val b = add(shelf, "精读")
            val c = add(shelf, "待读")
            val other = add(fav, "同行")
            runBlocking {
                store.changePrefs(shelf) { it.copy(activeId = a.id, preferredId = -1, showTabs = true) }
                store.changePrefs(fav) { it.copy(activeId = other.id, preferredId = -1, showTabs = true) }
            }
            model.prefs.shelfUses3dView = false
            model.prefs.favoritesUse3dView = false
            model.prefs.shelfDragHintShown = 3
            val today = MutableStateFlow(0L)
            val days = MutableStateFlow(0)
            var english = false
            ui.mainClock.autoAdvance = false
            ui.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWenkuReduceMotion provides true) {
                        english = LocalStrings.current.isEnglish
                        CategoryPromptHost(model)
                        val books by model.visibleBooks.collectAsState()
                        val categories by model.allCategories.collectAsState()
                        val favorites by model.favoriteItems.collectAsState()
                        HomeScreen(
                            books = books, categories = categories, favoriteItems = favorites,
                            categoryModel = model, onBookClick = { fail("Unexpected navigation") },
                            onImportClick = { model.importBooks(listOf(Uri.fromFile(first))) },
                            onAddCategory = model::addCategory, onSettingsClick = {},
                            onNavigateToShelf = {}, onNavigateToStats = {}, todayReadSecondsFlow = today,
                            streakDaysFlow = days, onDeleteBook = {}, onMoveBook = { _, _ -> },
                        )
                    }
                }
            }
            fun ids(board: CategoryBoard) = runBlocking { store.groups(board).filterNot { it.system }.map { it.id } }
            groupIds = ids(shelf)
            ready(hasTestTag("category_empty_state_action_button")).performClick()
            choice(a.id).assertIsOff().performClick()
            choice(b.id).assertIsOff().performClick()
            apply()
            fun books() = model.visibleBooks.value.filter { it.title.endsWith(stamp) }
            until("First import") { books().size == 1 && model.importProgress.value == null }
            assertEquals(setOf(a.name, b.name), books().single().memberNames)
            // Set the preference through the shelf's manager, not the favorite manager.
            val manage = if (english) "Manage categories" else "分类管理"
            ui.onAllNodesWithText(manage).onFirst().assertIsDisplayed().performClick()
            ready(hasText(if (english) "Ask every time" else "每次询问")).performClick()
            ui.mainClock.advanceTimeBy(600)
            val destination = hasTestTag("category_preferred_${a.id}")
            // Three fixed rows (options, selector, Ask), then the system default.
            ui.onNodeWithTag("category_manager_rows").performScrollToIndex(4 + groupIds.indexOf(a.id))
            ui.mainClock.advanceTimeBy(600)
            ready(destination).performClick()
            until("Shelf destination not saved") {
                model.categoryUi.preferences.value.any { it.board == shelf.name && it.preferredId == a.id }
            }
            ui.onNodeWithContentDescription(tr("关闭面板")).performClick()
            until("Manager did not dismiss") { !com.example.ui.wenku.WenkuSheetRegistry.anyOpen }
            ui.runOnUiThread { model.importBooks(listOf(Uri.fromFile(second))) }
            until("Preferred category not applied") { books().size == 2 && model.importProgress.value == null }
            assertEquals(setOf(a.name), books().single { it.title == second.nameWithoutExtension }.memberNames)
            // First favorite must still ask. A same-named shelf category is unrelated.
            groupIds = ids(fav)
            ui.runOnUiThread { model.toggleFavorite(work, true) }
            choice(other.id).assertIsOff().performClick()
            assertEquals(fav, model.categoryUi.prompt.value?.board)
            ui.onNode(hasTestTag("category_choice_${other.id}") and hasText(other.name)).assertExists()
            apply()
            fun favorite() = model.favoriteItems.value.find { it.favorite.comicId == work.id }?.favorite
            until("Favorite not published") { favorite() != null }
            assertEquals(setOf(other.name), favorite()!!.memberNames)
            groupIds = ids(shelf)
            val card = hasContentDescription(first.nameWithoutExtension) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)
            ready(card).performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
            ready(hasText(tr("全选"))).performClick()
            ready(hasText(tr("分类"))).performClick()
            choice(a.id).assertIsOn()
            val half = SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Indeterminate)
            choice(b.id).assert(half).performClick()
            choice(b.id).assertIsOff().performClick()
            choice(b.id).assertIsOn().performClick()
            choice(b.id).assert(half)
            choice(c.id).assertIsOff().performClick()
            apply()
            until("Bulk edit not published") { books().size == 2 && books().all { it.inCategory(c.name) } }
            assertEquals(setOf(a.name, b.name, c.name), books().single { it.title == first.nameWithoutExtension }.memberNames)
            assertEquals(setOf(a.name, c.name), books().single { it.title == second.nameWithoutExtension }.memberNames)
            assertEquals(setOf(other.name), favorite()!!.memberNames)
        } finally {
            model.prefs.shelfUses3dView = old3d
            model.prefs.favoritesUse3dView = oldFav3d
            model.prefs.shelfDragHintShown = oldHint
            runBlocking {
                db.bookDao().getAllBooksSync().filter {
                    it.title == first.nameWithoutExtension || it.title == second.nameWithoutExtension
                }.forEach { db.bookDao().deleteBook(it) }
                db.favoriteDao().deleteFavorite(work.sourceId, work.id)
                store.changePrefs(shelf) { previous.first }
                store.changePrefs(fav) { previous.second }
                groups.asReversed().forEach { (board, group) -> store.delete(board, group) }
            }
            first.delete()
            second.delete()
        }
    }
}
