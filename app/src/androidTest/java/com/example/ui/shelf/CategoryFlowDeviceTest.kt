package com.example.ui.shelf

import android.net.Uri
import android.os.Build
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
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

    private fun managerRow(id: Int): SemanticsNodeInteraction {
        val tag = hasTestTag("category_row_$id")
        val list = ready(hasTestTag("category_manager_rows"))
        if (!ui.onNode(tag).isDisplayed()) list.performScrollToNode(tag)
        return ready(tag)
    }

    // The system IME is measured in real time, independently of Compose's paused frame clock.
    // Inject the actual tap only once the same button is stable through the platform animation.
    private fun tapAfterIme(tag: String) {
        val button = ready(hasTestTag(tag)).performScrollTo().assertIsEnabled()
        var last = button.fetchSemanticsNode().boundsInRoot
        var since = android.os.SystemClock.uptimeMillis()
        until("Moving button $tag") {
            val current = button.fetchSemanticsNode().boundsInRoot
            if (current != last) {
                last = current
                since = android.os.SystemClock.uptimeMillis()
            }
            android.os.SystemClock.uptimeMillis() - since >= 450
        }
        button.assertIsDisplayed().performTouchInput { click(center) }
    }

    private fun drag(id: Int, beforeDrop: () -> Unit) {
        ui.mainClock.advanceTimeBy(700)
        val grip = ui.onNodeWithTag("category_grip_$id", useUnmergedTree = true)
        grip.assertIsDisplayed().performTouchInput { down(center) }
        ui.mainClock.advanceTimeBy(800)
        grip.performTouchInput {
            advanceEventTime(800)
            repeat(7) { moveBy(Offset(0f, height * .23f), 32) }
        }
        ui.mainClock.advanceTimeBy(80)
        beforeDrop()
        grip.performTouchInput { up() }
        ui.mainClock.advanceTimeBy(600)
    }

    @Test fun lockedRowNeverPublishesItsCountSortOrMembershipAndStopsDrag() {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.MODEL.contains("sdk", true))
        val groups = listOf(CategoryItem(1, DEFAULT_CATEGORY, 0, "", false),
            CategoryItem(2, "Before", 1, "0", false),
            CategoryItem(3, "Hidden", 2, "2", true, true),
            CategoryItem(4, "After", 3, "1", false))
        val counts = mapOf(1 to 5, 2 to 6, 3 to 984, 4 to 7)
        val request = com.example.CategoryPrompt(CategoryBoard.SHELF, listOf(setOf(3)), false,
            CoverAccess(true, emptySet(), true))
        var picker by mutableStateOf(false)
        var unlockRequests = 0
        var moves = 0
        ui.mainClock.autoAdvance = false
        ui.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides false, LocalReduceMotion provides true) {
                    if (picker) CategorySelectionSheet(request, groups.drop(1), setOf(3), counts) { _, _ -> error("create") }
                    else CategoryManagerSheet(
                        board = CategoryBoard.SHELF, groups = groups, prefs = CategoryPreferences("SHELF"),
                        lockedIds = setOf(3), counts = counts, privacyModeEnabled = true, onBoardChange = null,
                        onChoose = { error("Do not navigate on expand") }, onUnlock = { unlockRequests++ },
                        onPreferred = {}, onTabs = {}, onCounts = {}, onMove = { _, _, _, _ -> moves++ },
                        onSort = { _, _, _ -> error("sort") }, onCreateInline = { _, _ -> error("create") },
                        onRename = { _, _, _ -> error("rename") }, onDelete = { _, _ -> error("delete") },
                        onToggleProtected = { _, _ -> error("unprotect") }, onGoToPrivacySettings = {},
                        onDismiss = { error("dismiss") })
                }
            }
        }
        managerRow(3).assert(hasText("Hidden")).assert(!hasText("984"))
            .assert(!hasText("↓", substring = true)).performClick()
        ui.onNodeWithTag("category_board_FAVORITES").assertDoesNotExist()
        ui.onNodeWithTag("category_delete").assertDoesNotExist()
        ui.onNodeWithTag("category_protect").assertDoesNotExist()
        ui.onNodeWithTag("category_sort_2").assertDoesNotExist()
        ui.onNodeWithTag("category_grip_3", useUnmergedTree = true).assertDoesNotExist()
        ready(hasTestTag("category_unlock_3")).performClick()
        assertEquals(1, unlockRequests)
        managerRow(3).performClick()
        drag(2) { assertEquals(0, moves) }
        assertEquals(0, moves)
        val dest = hasTestTag("category_destination")
        ready(hasTestTag("category_manager_rows")).performScrollToNode(dest)
        ready(dest).performScrollTo().performClick()
        ready(hasTestTag("category_preferred_2"))
        ui.onNodeWithTag("category_preferred_3").assertDoesNotExist()
        ui.runOnIdle { picker = true }
        ready(hasTestTag("category_choice_3")).assertIsNotEnabled().assertIsOff().assert(!hasText("984"))
        ready(hasTestTag("category_apply")).assertIsNotEnabled()
    }

    @Test fun firstAddBothBoardsAndEditMixedShelfSelection() = exerciseHome(reduced = true)

    @Test fun animatedManagerAndPicker() = exerciseHome(reduced = false)

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun exerciseHome(reduced: Boolean) {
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
                    CompositionLocalProvider(LocalReduceMotion provides reduced, LocalWenkuReduceMotion provides reduced) {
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
            // The real Home entry retains the manager for all inline edits.
            managerRow(b.id).performClick()
            ready(hasTestTag("category_sort_1")).performClick()
            fun live(id: Int) = runBlocking { store.groups(shelf).single { it.id == id } }
            until("Title sort not saved") { live(b.id).let { it.mode == "1" && !it.descending } }
            // Room commit and the Compose collector are asynchronous; wait for BOTH before the next tap.
            ready(hasTestTag("category_sort_1") and isSelected()).assertIsSelected().performClick()
            until("Direction did not flip") {
                live(b.id).descending && model.allCategories.value.any { it.id == b.id && it.descending }
            }
            managerRow(b.id).performClick()
            val priorOrder = ids(shelf)
            drag(a.id) { assertEquals("No writes before release", priorOrder, ids(shelf)) }
            until("Release did not persist the draft") { ids(shelf).takeLast(3) == listOf(b.id, a.id, c.id) }
            until("Reordered rows not published") {
                model.allCategories.value.filter { it.id in priorOrder }.map { it.id } == ids(shelf)
            }
            val actions = managerRow(a.id).fetchSemanticsNode().config[SemanticsActions.CustomActions]
            assertTrue(actions.size >= 2)
            ui.runOnIdle { assertTrue(actions.first().action()) }
            until("Accessibility move failed") { ids(shelf) == priorOrder }
            ready(hasTestTag("category_board_FAVORITES")).performClick()
            managerRow(other.id).assert(hasText(other.name)).performClick()
            ui.onNodeWithTag("category_protect").assertDoesNotExist()
            ready(hasTestTag("category_board_SHELF")).performClick()
            ready(hasTestTag("category_new")).performClick()
            val temporary = "Temp$stamp"
            val renamed = "Rename$stamp"
            ready(hasTestTag("category_name")).performTextInput(temporary)
            ready(hasTestTag("category_name")).performImeAction()
            until("Inline create failed") { model.allCategories.value.any { it.name == temporary } }
            val extra = model.allCategories.value.single { it.name == temporary }.id
            managerRow(extra).performClick()
            ready(hasTestTag("category_rename")).performClick()
            ready(hasTestTag("category_rename_input")).performTextReplacement(renamed)
            tapAfterIme("category_rename_input_save")
            until("Inline rename failed") { model.allCategories.value.any { it.name == renamed } }
            managerRow(extra).assert(hasText(renamed))
            tapAfterIme("category_delete")
            assertEquals(renamed, live(extra).name)
            ready(hasTestTag("category_confirm_delete")).performClick()
            until("Inline delete failed") { model.allCategories.value.none { it.id == extra } }
            assertEquals(listOf(other.id), ids(fav).filter { it == other.id })
            val settings = hasTestTag("category_destination")
            ready(hasTestTag("category_manager_rows")).performScrollToNode(settings)
            ready(settings).performScrollTo().performClick()
            val destination = hasTestTag("category_preferred_${a.id}")
            ready(hasTestTag("category_preferred_menu")).performScrollToNode(destination)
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
            ready(hasTestTag("category_new")).performClick()
            val newFavorite = "Pick$stamp"
            ready(hasTestTag("category_name")).performTextInput(newFavorite)
            ready(hasTestTag("category_name")).performImeAction()
            until("Picker creation") { model.favoriteCategories.value.any { it.name == newFavorite } }
            val picked = model.favoriteCategories.value.single { it.name == newFavorite }.item()
            groups += fav to picked
            groupIds = ids(fav)
            choice(picked.id).assertIsOn()
            tapAfterIme("category_choice_${picked.id}")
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
            ui.mainClock.advanceTimeBy(700)
            ui.onAllNodesWithText(manage).onFirst().assertIsDisplayed().performClick()
            managerRow(c.id).performClick()
            assertEquals(a.id, runBlocking { store.prefs(shelf).activeId })
            ready(hasTestTag("category_view_${c.id}")).performClick()
            until("Explicit view did not select and close") {
                !com.example.ui.wenku.WenkuSheetRegistry.anyOpen &&
                    model.categoryUi.preferences.value.any { it.board == shelf.name && it.activeId == c.id }
            }
            assertEquals(other.id, runBlocking { store.prefs(fav).activeId })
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
                for (board in listOf(shelf, fav)) {
                    store.groups(board).filter { group ->
                        groups.any { it.first == board && it.second.id == group.id } ||
                            group.name in setOf("Temp$stamp", "Rename$stamp", "Pick$stamp")
                    }.forEach { store.delete(board, it) }
                }
            }
            first.delete()
            second.delete()
        }
    }
}
