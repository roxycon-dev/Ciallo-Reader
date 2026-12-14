package com.example.ui.comic

import android.graphics.Bitmap
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.Chapter
import com.example.data.DEFAULT_CATEGORY
import com.example.data.PublicationIndex
import com.example.data.favorite.favoriteKey
import com.example.ui.ComicReaderScreen
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.shelf.localComicNeighbours
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

private val ordinary = CategoryEntity(5, DEFAULT_CATEGORY)
private val safe = CategoryEntity(9, "protected", true)
private fun issue(id: Int, title: String, category: CategoryEntity = ordinary) =
    Book(id = id, title = title, category = category.name, filePath = "synthetic/$id",
        contentType = "COMIC", lastReadTime = 1000L - id)

private fun permission(row: List<Book>, unlocked: Set<Int> = emptySet(),
    favorites: List<String> = emptyList(), favoritesLocked: Boolean = false) =
    ComicPermission(true, PublicationIndex.build(row, listOf(ordinary, safe), favorites),
        unlocked, favoritesLocked)

class ComicReaderAccessW5Test {
    @Test fun standaloneNextBookSkipsLockedCategoriesAndRechecksALateClick() {
        val first = issue(1, "first")
        val hidden = issue(2, "must never appear", safe)
        val next = issue(3, "next")
        val rows = listOf(first, hidden, next)
        var current = permission(rows)
        val public = ComicReaderAccess(current) { current }
        assertEquals(first to next, first to localComicNeighbours(first, public.visible(rows), false).second)
        assertNull(public.destination(first.id, first, hidden, rows))
        assertEquals(next, public.destination(first.id, first, next, rows))
        current = permission(rows, setOf(safe.id))
        val admitted = ComicReaderAccess(current) { current }
        assertEquals(hidden, localComicNeighbours(first, admitted.visible(rows), false).second)
        assertEquals(hidden, admitted.destination(first.id, first, hidden, rows))
        assertNull(admitted.chapterTitle(first, hidden))
        current = permission(rows)
        assertNull(admitted.destination(first.id, first, hidden, rows))
        assertEquals(listOf(first, next), admitted.visible(rows))
        assertNull(admitted.destination(first.id, next, first, rows))
        assertNull(admitted.destination(first.id, first, next, rows - next))
        assertNull(admitted.destination(first.id, first, next, rows + next))
        assertNull(admitted.destination(first.id, first, next, rows - next + next.copy(category = safe.name)))
    }

    @Test fun onlyAnAuthorizedSiblingChapterCanSupplyTheTitle() {
        val a = issue(10, "same · first", safe).copy(sourceId = "s", comicId = "work")
        val b = a.copy(id = 11, title = "same · legacy", comicChapterTitle = "adjacent")
        val rows = listOf(a, b)
        val favorite = listOf(favoriteKey("s", "work"))
        var current = permission(rows, setOf(safe.id), favorite)
        val access = ComicReaderAccess(current) { current }
        assertEquals("adjacent", access.chapterTitle(a, b))
        assertEquals("legacy", access.chapterTitle(a, b.copy(comicChapterTitle = null)))
        assertNull(access.chapterTitle(a, b.copy(category = ordinary.name)))
        assertNull(access.chapterTitle(a, b.copy(sourceId = "other")))
        assertNull(access.chapterTitle(a, b.copy(comicId = "other")))
        current = current.copy(favoritesLocked = true)
        assertNull(access.chapterTitle(a, b))
        assertTrue(access.permitsNow(a.id))
        current = current.copy(unlocked = emptySet())
        assertNull(access.chapterTitle(a, b))
        assertFalse(access.permitsNow(a.id))
        assertTrue(access.visible(rows).isEmpty())
    }

    @Test fun coldOrAmbiguousDataFailsClosedButAnUnprotectedImportDoesNotNeedTheIndex() {
        val a = issue(40, "public")
        val b = issue(41, "public 2")
        val rows = listOf(a, b)
        var current = ComicPermission(false)
        val access = ComicReaderAccess(current) { current }
        assertTrue(access.ready)
        assertTrue(access.permitsNow(a.id))
        assertEquals(b, access.destination(a.id, a, b, rows))
        current = ComicPermission(true)
        assertFalse(access.permitsNow(a.id))
        assertTrue(access.visible(rows).isEmpty())
        current = permission(rows + b)
        assertNull(access.destination(a.id, a, b, rows))
        current = permission(listOf(a, b.copy(category = "orphan")))
        assertNull(access.destination(a.id, a, b, rows))
        current = permission(listOf(a, b.copy(contentType = "NOVEL")))
        assertNull(access.destination(a.id, a, b, rows))
        current = permission(rows)
        assertEquals(b, access.destination(a.id, a, b, rows))
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
class ComicReaderGateW5Test {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private fun syntheticPage(first: Book): List<Chapter> {
        val file = File(compose.activity.cacheDir, "safe-test-leaf.png")
        val pixels = Bitmap.createBitmap(180, 260, Bitmap.Config.ARGB_8888)
        pixels.eraseColor(android.graphics.Color.CYAN)
        file.outputStream().use { pixels.compress(Bitmap.CompressFormat.PNG, 100, it) }
        pixels.recycle()
        val pages = listOf(Chapter(1, first.id, 0, "page", file.absolutePath))
        ComicSettingsStore(compose.activity).saveBookConfig("local_${first.id}", ComicReaderConfig(
            fit = ComicFit.FIT_PAGE, pageAnim = ComicPageAnim.NONE, direction = ComicDirection.LTR,
            gestureEdgeSwipe = false))
        return pages
    }

    @Test fun revokingOnlyANeighborDoesNotLatchOutTheNextPermittedBook() {
        val first = issue(101, "start")
        val protected = issue(102, "must not open", safe)
        val fallback = issue(103, "permitted")
        val pages = syntheticPage(first)
        val books = listOf(first, protected, fallback)
        var grant by mutableStateOf(permission(books, setOf(safe.id)))
        var latest = grant
        var selected = first
        val attempts = mutableListOf<Int>()
        val opened = mutableListOf<Int>()
        compose.setContent {
            MaterialTheme {
                val access = remember(grant) { ComicReaderAccess(grant) { latest } }
                ComicReaderScreen(first, pages, onBack = {}, onUpdateProgress = { _, _, _, _ -> },
                    onRecordTime = {}, libraryBooks = access.visible(books), onOpenBook = { candidate ->
                        attempts.add(candidate.id)
                        access.destination(first.id, selected, candidate, books)?.let {
                            selected = it
                            opened.add(it.id)
                        }
                    })
            }
        }
        fun next(): () -> Boolean {
            val button = compose.onNodeWithText("下一本")
            // The HUD exposes its semantics before the initial inset/layout pass.
            compose.waitUntil(10_000) { button.isDisplayed() }
            return checkNotNull(button.assertIsDisplayed().assertIsEnabled().fetchSemanticsNode()
                .config[SemanticsActions.OnClick].action)
        }
        val stale = next()
        compose.runOnIdle {
            latest = permission(books)
            assertTrue(stale())
            assertEquals(listOf(protected.id), attempts)
            assertTrue(opened.isEmpty())
            grant = latest
        }
        // The first volume and its pages remain mounted throughout.
        val fresh = next()
        compose.runOnIdle {
            assertTrue(fresh())
            assertEquals(listOf(protected.id, fallback.id), attempts)
            assertEquals(listOf(fallback.id), opened)
            assertTrue(fresh()) // stale former reader is no longer the owner
            assertEquals(listOf(fallback.id), opened)
        }
    }

    @Test fun coldRouteDoesNotPopOrExposePagesAndRelockRevokesTheActualReaderAndTitle() {
        val first = issue(20, "合成系列 · 第一话", safe).copy(sourceId = "offline",
            comicId = "synthetic", comicChapterIndex = 0)
        val second = first.copy(id = 21, title = "合成系列 · 第二话", comicChapterTitle = "珊瑚海",
            comicChapterIndex = 1)
        val books = listOf(first, second)
        val pages = syntheticPage(first)
        var grant by mutableStateOf(ComicPermission(true))
        var latest = grant
        var selected by mutableStateOf<Book?>(second)
        var exits = 0
        val restored = mutableListOf<Int>()
        val opened = mutableListOf<Int>()
        val attempts = mutableListOf<Int>()
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    val access = remember(grant) { ComicReaderAccess(grant) { latest } }
                    ComicReaderGate(first.id, selected, access, restore = {
                        restored.add(it); selected = first; true
                    }, onExit = { exits++ }) { current ->
                        ComicReaderScreen(current, pages, onBack = { exits++ },
                            onUpdateProgress = { _, _, _, _ -> }, onRecordTime = {},
                            libraryBooks = access.visible(books),
                            chapterLabel = { access.chapterTitle(current, it) },
                            onOpenBook = {
                                attempts.add(it.id)
                                access.destination(first.id, selected, it, books)?.let { row -> opened.add(row.id) }
                            })
                    }
                }
            }
        }
        fun publish(permission: ComicPermission) {
            compose.runOnIdle { latest = permission; grant = permission }
            compose.waitForIdle()
        }
        fun noDetails() {
            compose.onNodeWithContentDescription("阅读进度").assertDoesNotExist()
            compose.onNodeWithText("合成系列", substring = true).assertDoesNotExist()
            compose.onNodeWithText("珊瑚海", substring = true).assertDoesNotExist()
            assertEquals(0, exits)
        }
        noDetails()
        publish(permission(books))
        noDetails()
        assertTrue(restored.isEmpty())
        publish(permission(books, setOf(safe.id)))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription("阅读进度").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(listOf(first.id), restored)
        val root = compose.onRoot()
        compose.mainClock.autoAdvance = false
        try {
            root.performTouchInput {
                down(center)
                repeat(6) { moveBy(Offset(-16f, 0f), 25) }
            }
            compose.mainClock.advanceTimeBy(32)
            compose.onNodeWithText("珊瑚海", substring = true).assertIsDisplayed()
            root.performTouchInput { cancel() }
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitForIdle()
        assertTrue(opened.isEmpty())
        // Capture the actual enabled button's action before revoking, then
        // release it in the *same UI turn*. A fresh performClick() after
        // revocation can wait for a new layout and miss the stale callback.
        fun nextAction(): () -> Boolean {
            val button = compose.onNodeWithText("下一话")
            compose.waitUntil(10_000) { button.isDisplayed() }
            return checkNotNull(button.assertIsDisplayed().assertIsEnabled().fetchSemanticsNode()
                .config[SemanticsActions.OnClick].action)
        }
        val queued = nextAction()
        compose.runOnIdle {
            latest = permission(books)
            assertTrue(queued())
            assertEquals(listOf(second.id), attempts)
            assertTrue(opened.isEmpty())
        }
        publish(latest)
        noDetails()
        publish(permission(books, setOf(safe.id)))
        compose.waitUntil(10_000) { compose.onAllNodesWithText("下一话").fetchSemanticsNodes().isNotEmpty() }
        val fresh = nextAction()
        compose.runOnIdle {
            assertTrue(fresh())
            assertEquals(listOf(second.id, second.id), attempts)
            assertEquals(listOf(second.id), opened)
            assertEquals(0, exits)
        }
    }
}
