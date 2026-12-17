package com.example.ui.shelf

import androidx.activity.ComponentActivity
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.example.MainViewModel
import com.example.data.*
import com.example.data.favorite.FavoriteEntity
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import com.example.ui.HomeScreen
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.LocalWenkuReduceMotion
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
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h1750dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkDropMotionTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun shelfUsesAnimatedGapAndLocalImpact() = exercise(false, false)
    @Test fun favoriteUsesAnimatedGapAndLocalImpact() = exercise(true, false)
    @Test fun archiveWaitsForSlotLandingBeforeRefolding() = exercise(false, true)
    @Test fun favoriteArchiveWaitsForSlotLandingBeforeRefolding() = exercise(true, true)
    @Test fun quickReleaseHandsOffWhileStillLifting() = exercise(false, false, quick = true)
    @Test fun favoriteQuickReleaseAlsoTargetsFinalSlot() = exercise(true, false, quick = true)
    @Test fun reducedMotionSkipsFlightAndShake() = exercise(false, false, reduced = true)

    private fun frame(ms: Long = 16) {
        ui.mainClock.advanceTimeBy(ms)
        ui.waitForIdle()
    }

    private fun until(message: String, condition: () -> Boolean) {
        try {
            ui.waitUntil(10_000) {
                frame(80)
                condition()
            }
        } catch (failure: ComposeTimeoutException) { throw AssertionError(message, failure) }
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun exercise(favorites: Boolean, archive: Boolean, reduced: Boolean = false, quick: Boolean = false) {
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

        val dao = db.bookDao()
        val titles = List(7) { "Motion $it" }
        val keys = mutableListOf<String>()
        try {
            PreferencesManager(ui.activity).apply {
                shelfUses3dView = archive && !favorites
                favoritesUse3dView = archive && favorites
                shelfDragHintShown = 3
            }
            val group = runBlocking {
                model.repository.ensureDefaultCategory()
                val current = store.create(board, "Origin group")
                store.create(board, "Other group")
                titles.forEachIndexed { i, title ->
                    if (favorites) {
                        val cat = db.favoriteDao().favoriteCategoriesSync().single { it.id == current.id }
                        val fav = FavoriteEntity("fixture", "work$i", title, sortOrder = i,
                            favoritedAt = 100L - i, categoryMemberships = setOf(cat))
                        keys.add(fav.orderKey())
                        db.favoriteDao().insertFavorite(fav)
                    } else {
                        val stored = dao.insertBookWithChapters(Book(title = title, filePath = "fixture:$i",
                            lastReadTime = 500L - i), emptyList())
                        store.editBooks(listOf(stored), MembershipDelta(setOf(current.id)))
                        keys.add(stored.orderKey())
                    }
                }
                store.sort(board, current, if (favorites) FAVORITES_MANUAL else SHELF_MANUAL, false)
                store.changePrefs(board) { it.copy(activeId = current.id, showTabs = true) }
                current
            }
            fun ranks() = runBlocking { dao.categoryWorkRanks(board.name, group.id).map { it.workKey } }
            val today = MutableStateFlow(0L)
            val streak = MutableStateFlow(0)
            ui.mainClock.autoAdvance = false
            ui.setContent {
                CompositionLocalProvider(LocalReduceMotion provides reduced, LocalWenkuReduceMotion provides reduced) {
                    MaterialTheme {
                        val books by model.visibleBooks.collectAsState()
                        val categories by model.allCategories.collectAsState()
                        val liked by model.favoriteItems.collectAsState()
                        HomeScreen(books = books, categories = categories, favoriteItems = liked, categoryModel = model,
                            onBookClick = { fail("Unexpected reader open") }, onImportClick = {}, onAddCategory = {},
                            onSettingsClick = {}, onNavigateToShelf = {}, onNavigateToStats = {},
                            todayReadSecondsFlow = today, streakDaysFlow = streak, onDeleteBook = { fail("Unexpected removal") },
                            onMoveBook = { _, _ -> }, onDeleteDownloads = { _, _ -> fail("Unexpected removal") },
                            onRemoveFavorites = { fail("Unexpected removal") })
                    }
                }
            }

            fun card(i: Int) = ui.onNode(hasContentDescription(titles[i]) and hasClickAction() and !hasTestTag("shelf_hero_card"))
            fun rect(i: Int) = card(i).fetchSemanticsNode().boundsInRoot
            fun rail() = ui.onNode(hasContentDescription("《Motion 0》", substring = true) and isSelected())
            val root = ui.onRoot()
            val lift = ui.onNodeWithTag("shelf_lift_0")
            val flight = ui.onNodeWithTag("shelf_flight_0")
            val start = if (archive) rail() else card(0)
            until("Missing start node") { start.isDisplayed() }
            frame(1200)
            val press = start.fetchSemanticsNode().boundsInRoot.center
            root.performTouchInput { down(press) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(700))
            frame(700)
            root.performTouchInput { advanceEventTime(700) }
            if (archive) {
                root.performTouchInput { moveTo(press + Offset(32f, -5f), 48) }
                frame(800)
                lift.assertIsDisplayed()
                card(2).assertIsDisplayed()
                // Return to slot zero before measuring the next insertion.
                val first = rect(0).center
                root.performTouchInput { moveTo(first, 48) }
                frame(800)
            }
            val a = rect(0)
            val b = rect(1)
            val c = rect(2)
            val far = rect(6)
            val destination = c.center + Offset(c.width * .28f, -12f)
            root.performTouchInput { moveTo(destination, 64) }
            if (quick) {
                frame(64)
                val last = lift.fetchSemanticsNode().boundsInRoot
                root.performTouchInput { up() }
                frame()
                val first = flight.fetchSemanticsNode().boundsInRoot
                assertEquals(last.width, first.width, 2f)
                assertTrue((first.center - last.center).getDistance() < 2f)
                val travel = List(20) { frame(); flight.fetchSemanticsNode().boundsInRoot.center.x }
                assertTrue("recoiled toward stale origin: $travel", travel.min() > c.center.x - 12f)
                frame(1200)
                assertEquals(c.center.x, rect(0).center.x, .6f)
                assertEquals(listOf(1, 2, 0, 3, 4, 5, 6).map(keys::get), ranks())
                return
            }
            val underFinger = List(21) { frame(); rect(1).center.x }
            println("gap: $underFinger; centers=${a.center.x},${b.center.x},${c.center.x}")
            assertTrue(ranks().isEmpty())
            lift.assertIsDisplayed()
            val between = underFinger.filter { it > a.center.x + 6f && it < b.center.x - 6f }
            if (reduced) assertTrue(between.isEmpty())
            else assertTrue("neighbor teleported: $underFinger", between.distinct().size >= 4)
            frame(600)
            assertEquals(a.center.x, rect(1).center.x, 1.0f)
            val raised = lift.fetchSemanticsNode().boundsInRoot
            val near = rect(2).center
            root.performTouchInput { up() }
            frame()
            if (!reduced) {
                val handedOff = flight.fetchSemanticsNode().boundsInRoot
                assertTrue("first frame snapped: $raised to $handedOff",
                    (raised.center - handedOff.center).getDistance() < 2.5f)
                assertEquals(raised.width, handedOff.width, 2f)
            } else flight.assertDoesNotExist()
            val path = mutableListOf<Float>()
            val vibration = List(26) {
                frame()
                if (!reduced && flight.isDisplayed()) path.add(flight.fetchSemanticsNode().boundsInRoot.center.x)
                assertEquals("old order flashed", a.center.x, rect(1).center.x, 1.0f)
                assertEquals("distant card moved", far.center.x, rect(6).center.x, .5f)
                rect(2).center.x - near.x
            }
            println("flight: $path; rebound: $vibration")
            if (reduced) assertTrue(vibration.all { kotlin.math.abs(it) <= .5f })
            else {
                assertTrue("no flight", path.distinct().size > 4)
                assertTrue("no outward response", vibration.min() < -1f)
                assertTrue("no opposite rebound", vibration.max() > .5f)
            }
            until("order not committed: ${ranks()}") {
                ranks() == listOf(1, 2, 0, 3, 4, 5, 6).map(keys::get)
            }
            frame(1200)
            flight.assertDoesNotExist()
            if (archive) rail().assertIsDisplayed() else {
                assertEquals(c.center.x, rect(0).center.x, .6f)
                assertEquals(b.center.x, rect(2).center.x, .6f)
            }
            if (!archive && !reduced) {
                fun dragTo(picked: Int, destination: Offset) {
                    val downAt = rect(picked).center
                    root.performTouchInput { down(downAt) }
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(700))
                    frame(700)
                    root.performTouchInput { advanceEventTime(700); moveTo(destination, 48) }
                    frame(350)
                    lift.assertIsDisplayed()
                }

                // Pick D then B (nonadjacent); the block must land in visible B,D order.
                card(3).performSemanticsAction(SemanticsActions.OnLongClick)
                frame(700)
                card(1).performSemanticsAction(SemanticsActions.OnClick)
                frame(700)
                val anchor = rect(0)
                dragTo(3, anchor.center + Offset(anchor.width * .28f, 0f))
                ui.onNodeWithTag("shelf_lift_1").assertIsDisplayed()
                root.performTouchInput { up() }
                frame()
                ui.onNodeWithTag("shelf_flight_1").assertIsDisplayed()
                val committed = listOf(2, 0, 1, 3, 4, 5, 6).map(keys::get)
                until("Group order: ${ranks()}") { ranks() == committed }
                frame(1100)
                assertEquals(a.center.x, rect(2).center.x, 1f)
                assertEquals(c.center.x, rect(1).center.x, 1f)

                // Cancellation must roll back the visible gap as well as leave Room alone.
                dragTo(2, destination)
                root.performTouchInput { cancel() }
                frame(1200)
                assertEquals(committed, ranks())
                assertEquals(a.center.x, rect(2).center.x, 1f)
                lift.assertDoesNotExist()
                card(2).assertIsSelected()

                // Category hit takes precedence, and must not persist a transient reflow.
                val pill = ui.onNodeWithText("Other group").fetchSemanticsNode().boundsInRoot
                dragTo(2, destination)
                root.performTouchInput { moveTo(pill.center, 80) }
                frame(350)
                root.performTouchInput { up() }
                until("Category drop did not add membership") {
                    val memberships = runBlocking {
                        if (favorites) db.favoriteDao().allFavoritesSync().single { it.title == titles[2] }.memberNames
                        else dao.getAllBooksSync().single { it.title == titles[2] }.memberNames
                    }
                    memberships == setOf("Origin group", "Other group")
                }
                assertEquals(committed, ranks())
            }
        } finally {
            model.viewModelScope.cancel()
            db.close()
            instance.set(null, old)
        }
    }
}
