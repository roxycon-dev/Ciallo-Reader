package com.example.ui.shelf

import androidx.activity.ComponentActivity
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.example.MainViewModel
import com.example.data.*
import com.example.data.favorite.FavoriteEntity
import com.example.i18n.LocalStrings
import com.example.ui.HomeScreen
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.LocalWenkuReduceMotion
import com.example.ui.wenku.WenkuSheetRegistry
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h1400dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CategoryRemovalEntryTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    @Test fun shelfGridRemovalKeepsDownloadsAndOtherMembershipsAndCancelKeepsBoth() = exercise(false)
    @Test fun favoritesManageFrom3DShelfUsesLocalRemovalNotUnfavorite() = exercise(true)

    private var english = false
    private fun label(zh: String, en: String) = if (english) en else zh

    private fun until(message: String, condition: () -> Boolean) {
        try {
            ui.waitUntil(10_000) {
                ui.mainClock.advanceTimeBy(96)
                ui.waitForIdle()
                condition()
            }
        } catch (failure: ComposeTimeoutException) { throw AssertionError(message, failure) }
    }

    private fun present(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        val node = ui.onNode(matcher)
        until("Expected $matcher") { node.isDisplayed() }
        return node
    }

    private fun click(node: SemanticsNodeInteraction) {
        node.performSemanticsAction(SemanticsActions.OnClick) {
            assertTrue(it())
            Snapshot.sendApplyNotifications()
        }
        ui.mainClock.advanceTimeBy(850)
        ui.waitForIdle()
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun exercise(favorites: Boolean) {
        val context = ui.activity.applicationContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val instance = AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }
        val old = instance.get(null)
        instance.set(null, db)
        val model = ui.runOnUiThread {
            runCatching { androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().build()) }
            ViewModelProvider(ui.activity)[MainViewModel::class.java]
        }
        val board = if (favorites) CategoryBoard.FAVORITES else CategoryBoard.SHELF
        val store = model.categoryUi.store
        var globalCalls = 0
        val first = "Only here"
        val shared = "In two categories"
        try {
            model.prefs.shelfUses3dView = false
            model.prefs.favoritesUse3dView = favorites
            model.prefs.shelfDragHintShown = 3
            val (current, other) = runBlocking {
                model.repository.ensureDefaultCategory()
                val current = store.create(board, "Origin group")
                val other = store.create(board, "Other group")
                if (favorites) {
                    val dao = db.favoriteDao()
                    val groups = dao.favoriteCategoriesSync().associateBy { it.id }
                    dao.insertFavorite(FavoriteEntity("fixture", "one", first, categoryMemberships = setOf(groups.getValue(current.id))))
                    dao.insertFavorite(FavoriteEntity("fixture", "two", shared,
                        categoryMemberships = setOf(groups.getValue(current.id), groups.getValue(other.id))))
                } else {
                    val dao = db.bookDao()
                    for ((i, title) in listOf(first, shared).withIndex()) {
                        val stored = dao.insertBookWithChapters(Book(title = title, filePath = "fixture:$i",
                            scrollOffset = i + 20, totalChapters = 1), listOf(
                            Chapter(bookId = 0, chapterOrder = 0, title = "Fixture", content = "body $i")))
                        store.editBooks(listOf(stored),
                            MembershipDelta(if (i == 0) setOf(current.id) else setOf(current.id, other.id)))
                    }
                }
                store.changePrefs(board) { it.copy(activeId = current.id) }
                current to other
            }
            val today = MutableStateFlow(0L)
            val streak = MutableStateFlow(0)
            ui.mainClock.autoAdvance = false
            ui.setContent {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWenkuReduceMotion provides true) {
                    MaterialTheme {
                        english = LocalStrings.current.isEnglish
                        val books by model.visibleBooks.collectAsState()
                        val categories by model.allCategories.collectAsState()
                        val liked by model.favoriteItems.collectAsState()
                        HomeScreen(books = books, categories = categories, favoriteItems = liked, categoryModel = model,
                            onBookClick = { fail("Unexpected reader open") }, onImportClick = {}, onAddCategory = {},
                            onSettingsClick = {}, onNavigateToShelf = {}, onNavigateToStats = {},
                            todayReadSecondsFlow = today, streakDaysFlow = streak, onDeleteBook = { globalCalls++ },
                            onMoveBook = { _, _ -> }, onDeleteDownloads = { _, _ -> globalCalls++ },
                            onRemoveFavorites = { globalCalls++ })
                    }
                }
            }
            val manage = if (favorites) present(hasTestTag("favorite_manage")) else
                present(hasText(label("管理", "Manage")) and hasClickAction())
            click(manage)
            for (title in listOf(first, shared)) {
                val card = present(hasContentDescription(title) and hasClickAction())
                click(card)
                card.assertIsSelected()
            }
            val local = hasText(label("移出分类", "Remove from category")) and hasClickAction()
            val global = if (favorites) label("从所有分类取消喜欢", "Unfavorite in all categories")
                else label("删除本地文件（所有分类）", "Delete local files (all categories)")
            val bare = if (favorites) label("取消喜欢", "Unfavorite") else label("删除下载", "Delete downloads")
            ui.onNodeWithText(bare).assertDoesNotExist()
            fun members() = runBlocking {
                if (favorites) db.favoriteDao().allFavoritesSync().associate { it.title to it.memberNames }
                else db.bookDao().getAllBooksSync().associate { it.title to it.memberNames }
            }
            val selectedRows = members()
            click(present(local))
            present(hasTestTag("shelf_local_confirm"))
            click(present(hasTestTag("shelf_remove_cancel")))
            until("Local cancel did not close") { !WenkuSheetRegistry.anyOpen }
            assertEquals(selectedRows, members())
            assertEquals(0, globalCalls)

            click(present(hasContentDescription(label("更多", "More")) and hasClickAction()))
            click(present(hasText(global) and hasClickAction()))
            present(hasTestTag("shelf_global_confirm"))
            click(present(hasTestTag("shelf_remove_cancel")))
            until("Global cancel did not close") { !WenkuSheetRegistry.anyOpen }
            assertEquals(selectedRows, members())
            assertEquals(0, globalCalls)

            click(present(local))
            click(present(hasTestTag("shelf_local_confirm")))
            until("Expected default and alternate category memberships") {
                members() == mapOf(first to setOf(DEFAULT_CATEGORY), shared to setOf(other.name))
            }
            assertEquals(0, globalCalls)
            assertEquals(current.id, runBlocking { store.prefs(board).activeId })
            if (!favorites) runBlocking {
                db.bookDao().getAllBooksSync().forEach { book ->
                    val i = if (book.title == first) 0 else 1
                    assertEquals("fixture:$i", book.filePath)
                    assertEquals(i + 20, book.scrollOffset)
                    assertEquals("body $i", db.bookDao().getChaptersListForBook(book.id).single().content)
                }
            }
        } finally {
            model.viewModelScope.cancel()
            db.close()
            instance.set(null, old)
        }
    }
}
