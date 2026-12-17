package com.example.ui.shelf

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.room.Room
import com.example.data.*
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.LocalWenkuReduceMotion
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** Mount the same touch host, grid slot resolver and database store used in Home.
 * No per-app lifecycle, cover downloads, native emulator or user data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h820dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkOrderHomeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun multiSelectUsesOnePhysicalHoldAndMoveAndWritesOnlyOnRelease() {
        val context = ui.activity.applicationContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val board = CategoryBoard.SHELF
        val dao = db.bookDao()
        val access = CoverAccess(false, emptySet(), false)
        val store = CategoryStore(db) { access }
        val state = ShelfSelectionState()
        try {
            val (group, books) = runBlocking {
                BookRepository(context, dao, db).ensureDefaultCategory()
                val category = store.create(board, "Fixture order")
                val items = (0..3).map { i ->
                    dao.insertBookWithChapters(Book(title = "Work $i", filePath = "test:$i"), emptyList())
                }
                store.editBooks(items, MembershipDelta(setOf(category.id)))
                store.sort(board, category, SHELF_MANUAL, false)
                category to items
            }
            val (a, b, c, d) = books
            val visible = books.associateBy { it.id.toString() }
            val keys = visible.keys.toList()
            var received: List<String>? = null
            var failure: Throwable? = null
            ui.mainClock.autoAdvance = false
            ui.setContent {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWenkuReduceMotion provides true) {
                    MaterialTheme {
                        val grid = rememberLazyGridState()
                        val scope = rememberCoroutineScope()
                        var origin by remember { mutableStateOf(Offset.Zero) }
                        ShelfSelectionHost(state, emptyList(), group.name, false,
                            onDropToCategory = { _, _ -> fail("Unexpected category drop") },
                            onDropToFavorite = { fail("Unexpected favorite drop") },
                            onCreateCategoryThenDrop = { fail("Unexpected new category drop") },
                            onTapItem = { fail("Unexpected reader tap") }, scrollBy = { 0f }, coverOf = {},
                            aliveKeys = visible.keys,
                            onWorkDrop = place@{ items, pointer ->
                                received = items
                                val drop = workDropAt(pointer, origin, grid.layoutInfo, keys, keys, items.toSet(), 0f)
                                    ?: return@place false
                                scope.launch {
                                    runCatching {
                                        store.reorderWorks(board, group, books.map { it.orderKey() },
                                            items.mapTo(hashSetOf()) { visible.getValue(it).orderKey() },
                                            WorkInsertion(visible.getValue(drop.anchor).orderKey(), drop.after),
                                            access, ContentMutationGate.epoch)
                                    }.onFailure { failure = it }
                                }
                                true
                            },
                        ) { bounds ->
                            LazyVerticalGrid(GridCells.Fixed(2),
                                Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }, state = grid) {
                                items(books, key = { it.id.toString() }) { book ->
                                    Box(Modifier.height(100.dp).then(bounds(book.id.toString())).testTag(book.title)) {
                                        Text(book.title)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            ui.mainClock.advanceTimeBy(400)
            ui.runOnIdle {
                state.enterSelection(c.id.toString())
                state.select(a.id.toString())
                Snapshot.sendApplyNotifications()
            }
            ui.mainClock.advanceTimeBy(200)
            val start = ui.onNodeWithTag(c.title).fetchSemanticsNode().boundsInRoot.center
            val last = ui.onNodeWithTag(d.title).fetchSemanticsNode().boundsInRoot
            ui.onRoot().performTouchInput { down(start) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900))
            ui.mainClock.advanceTimeBy(900)
            ui.onRoot().performTouchInput {
                advanceEventTime(900)
                moveTo(last.center + Offset(last.width * .21f, 0f), 80)
            }
            ui.mainClock.advanceTimeBy(350)
            fun ranks() = runBlocking { dao.categoryWorkRanks(board.name, group.id).map { it.workKey } }
            assertTrue("Still only a preview", ranks().isEmpty())
            ui.onRoot().performTouchInput { up() }
            assertEquals(listOf(c.id.toString(), a.id.toString()), received)
            ui.waitUntil(6_000) {
                ui.mainClock.advanceTimeBy(64)
                failure != null || ranks().isNotEmpty()
            }
            failure?.let { throw AssertionError("Room rejected a valid drop", it) }
            val committed = listOf(b,d,a,c).map { it.orderKey() }
            assertEquals(committed, ranks())
            ui.runOnIdle {
                received = null
                assertEquals(Offset.Unspecified, state.rootPointer)
                state.enterSelection(d.id.toString())
                Snapshot.sendApplyNotifications()
            }
            ui.mainClock.advanceTimeBy(100)
            ui.onRoot().performTouchInput { down(last.center) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900))
            ui.mainClock.advanceTimeBy(900)
            ui.runOnIdle {
                assertEquals(ShelfPhase.DRAGGING, state.phase)
                assertEquals("New pickup has not moved yet", Offset.Unspecified, state.rootPointer)
            }
            val bSlot = ui.onNodeWithTag(b.title).fetchSemanticsNode().boundsInRoot
            ui.onRoot().performTouchInput {
                advanceEventTime(900)
                moveTo(bSlot.center - Offset(bSlot.width * .21f, 0f), 80)
                cancel()
            }
            ui.mainClock.advanceTimeBy(350)
            assertNull("Cancel cannot execute a drop", received)
            assertEquals(committed, ranks())
        } finally {
            db.close()
        }
    }
}
