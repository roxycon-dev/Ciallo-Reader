package com.example.ui.shelf

import android.os.Build
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.MainViewModel
import com.example.data.*
import com.example.data.favorite.FavoriteEntity
import com.example.ui.HomeScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkOrderDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComicReaderTestActivity>()
    @Test fun flatShelfDragDropCancelTagsAndPhoneFavoriteManage() = exercise(false)
    @Test fun threeDimensionalShelfStartsTheSameDrag() = exercise(true)

    private fun until(message: String, predicate: () -> Boolean) {
        try { ui.waitUntil(12_000) { ui.mainClock.advanceTimeBy(64); predicate() } }
        catch (failure: ComposeTimeoutException) { throw AssertionError(message, failure) }
    }

    private fun node(matcher: SemanticsMatcher) = ui.onNode(matcher)
    private fun grid() = ui.onNodeWithTag("shelf_work_grid")
    private fun scroll(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        val target = node(matcher)
        if (!target.isDisplayed()) grid().performScrollToNode(matcher)
        ui.mainClock.advanceTimeBy(700)
        return target.assertIsDisplayed()
    }

    private fun hold(target: SemanticsNodeInteraction) {
        val p = target.fetchSemanticsNode().boundsInRoot.center
        ui.onRoot().performTouchInput { down(p) }
        // Input dispatch's long-press deadline is real uptime, not the Compose
        // animation clock. A paused test clock can advance 800ms instantly.
        android.os.SystemClock.sleep(520)
        ui.mainClock.advanceTimeBy(800)
        ui.onRoot().performTouchInput { advanceEventTime(800) }
    }

    private fun move(p: Offset) {
        ui.onRoot().performTouchInput { moveTo(p, 80) }
        ui.mainClock.advanceTimeBy(750)
    }

    private fun drop() = ui.onRoot().performTouchInput { up() }

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun exercise(threeD: Boolean) {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.MODEL.contains("sdk", true))
        val model = ui.runOnUiThread { ViewModelProvider(ui.activity)[MainViewModel::class.java] }
        val db = AppDatabase.getDatabase(ui.activity.applicationContext)
        val dao = db.bookDao()
        val store = model.categoryUi.store
        val board = CategoryBoard.SHELF
        val fav = CategoryBoard.FAVORITES
        val prior = runBlocking { store.prefs(board) to store.prefs(fav) }
        val old3d = model.prefs.shelfUses3dView
        val oldFav = model.prefs.favoritesUse3dView
        val oldHint = model.prefs.shelfDragHintShown
        val data = runBlocking {
            model.repository.ensureDefaultCategory()
            val source = store.create(board, "Source order")
            val target = store.create(board, "Target tag")
            val collection = store.create(fav, "Favorites custom")
            val books = (0..3).map {
                val book = Book(title = "Order book $it", filePath = "ordertest:$it", totalChapters = 1, scrollOffset = it + 100)
                dao.insertBookWithChapters(book, listOf(Chapter(bookId = 0, chapterOrder = 0, title = "Fixture", content = "Body $it")))
            }
            store.editBooks(books, MembershipDelta(setOf(source.id)))
            store.editBooks(listOf(dao.getBookById(books[3].id)!!), MembershipDelta(setOf(target.id)))
            store.sort(board, source, SHELF_MANUAL, false)
            store.changePrefs(board) { it.copy(activeId = source.id, showTabs = true) }
            store.changePrefs(fav) { it.copy(activeId = collection.id, showTabs = true) }
            val likes = (0..2).map { index -> FavoriteEntity("order-test", "work$index", "Order favorite $index",
                favoritedAt = 100L + index, sortOrder = index,
                categoryMemberships = setOf(db.favoriteDao().favoriteCategoriesSync().single { it.id == collection.id }))
            }
            likes.forEach { db.favoriteDao().insertFavorite(it) }
            store.sort(fav, collection, FAVORITES_MANUAL, false)
            Triple(listOf(source, target, collection), books, likes)
        }
        val (groups, books, likes) = data
        val favorite = likes.first()
        val (a, b, c, d) = books
        val (group, tag, collection) = groups
        fun ranks() = runBlocking { dao.categoryWorkRanks(board.name, group.id).map { it.workKey } }
        fun card(book: Book) = hasContentDescription(book.title)
        fun live(book: Book) = runBlocking { dao.getBookById(book.id)!! }
        val reduce = true
        try {
            model.prefs.shelfUses3dView = threeD
            model.prefs.favoritesUse3dView = false
            model.prefs.shelfDragHintShown = 3
            ui.mainClock.autoAdvance = false
            ui.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWenkuReduceMotion provides reduce) {
                        val allBooks by model.visibleBooks.collectAsState()
                        val categories by model.allCategories.collectAsState()
                        val favorites by model.favoriteItems.collectAsState()
                        val today = remember { MutableStateFlow(0L) }
                        val streak = remember { MutableStateFlow(0) }
                        HomeScreen(books = allBooks, categories = categories, favoriteItems = favorites, categoryModel = model,
                            onBookClick = { fail("Drag opened a book") }, onImportClick = {}, onAddCategory = model::addCategory,
                            onSettingsClick = {}, onNavigateToShelf = {}, onNavigateToStats = {}, todayReadSecondsFlow = today,
                            streakDaysFlow = streak, onDeleteBook = {}, onMoveBook = { _, _ -> })
                    }
                }
            }
            until("Synthetic books not published") { model.visibleBooks.value.count { it.filePath.startsWith("ordertest:") } == 4 }
            val first = if (threeD) hasContentDescription("《${a.title}》", substring = true) else card(a)
            val start = scroll(first)
            if (threeD) {
                hold(start)
                move(start.fetchSemanticsNode().boundsInRoot.center + Offset(36f, -8f))
                until("3D press did not hand off to cover grid") { node(card(c)).isDisplayed() }
            } else {
                hold(start)
                val bBounds = scroll(card(b)).fetchSemanticsNode().boundsInRoot
                move(bBounds.center + Offset(bBounds.width * .29f, 0f))
            }
            val destination = scroll(card(c)).fetchSemanticsNode().boundsInRoot
            move(destination.center + Offset(destination.width * .29f, 0f))
            assertTrue("No writes under pointer", ranks().isEmpty())
            drop()
            until("Direct release did not save order") { ranks() == listOf(b,c,a,d).map { it.orderKey() } }
            if (threeD) return

            // A group long press starts with the displayed selection, not selection insertion order.
            scroll(card(d)).performSemanticsAction(SemanticsActions.OnLongClick)
            scroll(card(b)).performSemanticsAction(SemanticsActions.OnClick)
            hold(scroll(card(d)))
            val target = scroll(card(c)).fetchSemanticsNode().boundsInRoot
            move(target.center + Offset(target.width * .29f, 0f))
            drop()
            until("Dispersed multi-selection was not moved as an ordered block") {
                ranks() == listOf(c,b,d,a).map { it.orderKey() }
            }
            // Let this gesture slide between works, then over the category pill. The
            // exact label outranks the draft reorder, and classification only adds.
            val start2 = scroll(card(c))
            val cat = hasText(tag.name)
            val pill = node(cat).fetchSemanticsNode().boundsInRoot
            hold(start2)
            val anchor = scroll(card(b)).fetchSemanticsNode().boundsInRoot
            move(anchor.center + Offset(anchor.width * .29f, 0f))
            move(pill.center)
            val former = ranks()
            drop()
            until("Tag drop did not add membership") { live(c).inCategory(tag.name) }
            assertTrue(live(c).inCategory(group.name))
            assertEquals(former, ranks())
            hold(scroll(card(c)))
            move(scroll(card(a)).fetchSemanticsNode().boundsInRoot.center)
            ui.onRoot().performTouchInput { cancel() }
            assertEquals(former, ranks())
            // Still selected after cancel. The primary work action changes membership, never files.
            val remove = hasText("移出分类") or hasText("Remove from category")
            until("Local remove not available") { node(remove and hasClickAction()).isDisplayed() }
            node(remove and hasClickAction()).performClick()
            val confirm = hasTestTag("shelf_local_confirm")
            until("Local remove confirmation unavailable") { node(confirm).isDisplayed() }
            node(confirm).performClick()
            until("Only source membership should disappear") { live(c).memberNames == setOf(tag.name) }
            assertEquals(c.scrollOffset, live(c).scrollOffset)
            assertEquals("Body 2", runBlocking { dao.getChaptersListForBook(c.id).single().content })
            ui.mainClock.advanceTimeBy(700)
            val favoriteNode = hasContentDescription(favorite.title)
            val favoriteTarget = scroll(hasContentDescription(likes.last().title)).fetchSemanticsNode().boundsInRoot
            hold(scroll(favoriteNode))
            move(favoriteTarget.center + Offset(favoriteTarget.width * .30f, 0f))
            drop()
            until("Favorite manual order did not change independently") {
                runBlocking { dao.categoryWorkRanks(fav.name, collection.id).map { it.workKey } } ==
                    (likes.drop(1) + favorite).map { it.orderKey() }
            }
            scroll(hasTestTag("favorite_manage")).performClick()
            scroll(favoriteNode).performSemanticsAction(SemanticsActions.OnClick)
            until("Favorite category removal unavailable") { node(remove and hasClickAction()).isDisplayed() }
            node(remove and hasClickAction()).performClick()
            until("Favorite removal confirmation unavailable") { node(confirm).isDisplayed() }
            node(confirm).performClick()
            until("Favorite did not go to Uncategorized") {
                runBlocking { db.favoriteDao().favorite(favorite.sourceId, favorite.comicId)?.memberNames == setOf(DEFAULT_CATEGORY) }
            }
        } finally {
            model.prefs.shelfUses3dView = old3d
            model.prefs.favoritesUse3dView = oldFav
            model.prefs.shelfDragHintShown = oldHint
            runBlocking {
                dao.getAllBooksSync().filter { it.filePath.startsWith("ordertest:") }.forEach { dao.deleteBook(it) }
                likes.forEach { db.favoriteDao().deleteFavorite(it.sourceId, it.comicId) }
                store.changePrefs(board) { prior.first }
                store.changePrefs(fav) { prior.second }
                store.delete(board, group)
                store.delete(board, tag)
                store.delete(fav, collection)
            }
        }
    }
}
