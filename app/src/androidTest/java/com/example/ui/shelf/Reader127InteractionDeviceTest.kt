package com.example.ui.shelf

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.BookRepository
import com.example.data.Chapter
import com.example.data.CategoryEntity
import com.example.data.DEFAULT_CATEGORY
import com.example.data.PreferencesManager
import com.example.source.DownloadChapterOrder
import com.example.ui.HomeScreen
import com.example.ui.comic.*
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import net.engawapg.lib.zoomable.ZoomState
import net.engawapg.lib.zoomable.zoomable
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Real pointer dispatch through production modifiers, including their parent/child arbitration. */
class Reader127InteractionDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun offlineChapterPickerDeletesOnlyTheConfirmedChapterAndStaysOpen() = checkChapterPicker(false)

    @Test fun switchingChapterOrderOnTheShelfIsReversibleAndPersistent() = checkChapterPicker(true)

    @OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
    private fun checkChapterPicker(hasCatalog: Boolean) {
        val title = "离线漫画排序测试"
        val books = listOf(119, 11, 2).mapIndexed { index, number ->
            Book(id = number, title = "$title · 第${number}章", filePath = "comics_$number", contentType = "COMIC",
                sourceId = "fixture", comicId = "series", comicChapterIndex = index.takeIf { hasCatalog })
        }
        val readTime = MutableStateFlow(0L)
        val streak = MutableStateFlow(0)
        val preferences = PreferencesManager(compose.activity)
        val previousShelfMode = preferences.shelfUses3dView
        val opened = mutableStateOf<Book?>(null)
        val availableBooks = mutableStateOf(books)
        val hapticCount = AtomicInteger()
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                hapticCount.incrementAndGet()
            }
        }
        val previousOrder = DownloadChapterOrder.byNumber(compose.activity, "fixture", "series")
        try {
            DownloadChapterOrder.setByNumber(compose.activity, "fixture", "series", false)
            preferences.shelfUses3dView = true
            compose.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(
                        LocalRenderQuality provides RenderQuality.MID,
                        LocalHapticFeedback provides haptics,
                    ) {
                        HomeScreen(
                            books = availableBooks.value,
                            categories = listOf(CategoryEntity(name = DEFAULT_CATEGORY)),
                            onBookClick = { opened.value = it },
                            onImportClick = {},
                            onAddCategory = {},
                            onSettingsClick = {},
                            onNavigateToShelf = {},
                            onNavigateToStats = {},
                            todayReadSecondsFlow = readTime,
                            streakDaysFlow = streak,
                            onDeleteBook = { chapter ->
                                availableBooks.value = availableBooks.value.filterNot { it.id == chapter.id }
                            },
                            onMoveBook = { _, _ -> },
                        )
                    }
                }
            }
            compose.onNodeWithText(title).performScrollTo().assertIsDisplayed().performClick()
            val nodes = listOf("第2章", "第11章", "第119章").map { compose.onNodeWithText(it) }
            compose.waitUntil(5_000) { nodes.all { it.isDisplayed() } }
            if (hasCatalog) {
                fun orderedIds() = nodes.indices.sortedBy { nodes[it].getUnclippedBoundsInRoot().top }
                val toggle = compose.onNodeWithText("按章号排序")
                assertEquals(listOf(2, 1, 0), orderedIds())
                toggle.performClick()
                compose.waitUntil(5_000) { orderedIds() == listOf(0, 1, 2) }
                assertTrue(DownloadChapterOrder.byNumber(compose.activity, "fixture", "series"))
                toggle.performClick()
                compose.waitUntil(5_000) { orderedIds() == listOf(2, 1, 0) }
                assertFalse(DownloadChapterOrder.byNumber(compose.activity, "fixture", "series"))
                return
            }
            val heights = nodes.map { it.assertIsDisplayed().getUnclippedBoundsInRoot().top }
            assertTrue(heights[0] < heights[1] && heights[1] < heights[2])
            val removeFirst = compose.onNodeWithContentDescription("删除「第2章」的下载")
            val confirm = compose.onNodeWithText("删除下载")
            val hapticsBeforeTap = hapticCount.get()
            removeFirst.performTouchInput { click() }
            compose.waitUntil(5_000) { confirm.isDisplayed() }
            assertTrue("The chapter delete control should request haptic feedback", hapticCount.get() > hapticsBeforeTap)
            compose.onNodeWithText("取消").performClick()
            compose.waitUntil(5_000) { !confirm.isDisplayed() }
            compose.runOnIdle { assertEquals(books, availableBooks.value) }

            removeFirst.performTouchInput { click() }
            compose.waitUntil(5_000) { confirm.isDisplayed() }
            compose.mainClock.autoAdvance = false
            try {
                confirm.performClick()
                compose.mainClock.advanceTimeBy(100)
                compose.runOnIdle { assertEquals(books, availableBooks.value) }
            } finally {
                compose.mainClock.autoAdvance = true
            }
            compose.waitUntil(5_000) { availableBooks.value == books.filterNot { it.id == 2 } }
            nodes[0].assertDoesNotExist()
            nodes[1].assertIsDisplayed()
            nodes[2].assertIsDisplayed()
            nodes[1].performTouchInput { click() }
            compose.waitUntil(5_000) { opened.value == books[1] }
        } finally {
            DownloadChapterOrder.setByNumber(compose.activity, "fixture", "series", previousOrder)
            preferences.shelfUses3dView = previousShelfMode
        }
    }

    @Test fun deletingDownloadedComicChapterLeavesOtherChaptersAndTheirFiles() = runBlocking {
        val context = compose.activity.applicationContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val workDirectory = File(context.filesDir, "comic-chapter-delete-${java.util.UUID.randomUUID()}").apply { mkdir() }
        try {
            val dao = db.bookDao()
            fun chapterDirectory(id: Int) = File(workDirectory, id.toString()).apply { mkdir() }
            suspend fun saveChapter(number: Int): Book {
                val directory = chapterDirectory(number)
                val image = File(directory, "page.jpg").apply { writeText("test image") }
                return dao.insertBookWithChapters(
                    Book(
                        title = "漫画 · 第${number}章",
                        filePath = directory.absolutePath,
                        contentType = "COMIC",
                        sourceId = "source",
                        comicId = "comic",
                    ),
                    listOf(Chapter(bookId = 0, chapterOrder = 0, title = "第 1 页", content = image.absolutePath)),
                )
            }
            val removed = saveChapter(1)
            val kept = saveChapter(2)
            val keptFile = File(workDirectory, "2/page.jpg")
            // A work-level ID match can describe another file. A comic chapter owns its own directory.
            val otherDownload = com.example.download.DownloadTaskEntity(
                com.example.download.DownloadManager.taskId("source", "comic"), "source", kept.title,
                "", null, "url", "comic", com.example.download.DownloadStatus.COMPLETED,
                0, 0, keptFile.absolutePath,
            )
            db.downloadTaskDao().insertOrUpdate(otherDownload)

            BookRepository(context, dao, db).deleteBook(removed)

            assertNull(dao.getBookByFilePath(removed.filePath))
            assertFalse(File(workDirectory, "1").exists())
            assertEquals(kept, dao.getBookByFilePath(kept.filePath))
            assertEquals(listOf(keptFile.absolutePath), dao.getChaptersListForBook(kept.id).map { it.content })
            assertTrue(keptFile.isFile)
        } finally {
            db.close()
            workDirectory.deleteRecursively()
        }
    }

    @Test fun androidResolvesAppDetailLinksToTheReaderActivity() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val link = com.example.library.SharedWorkLink.create("js_copy_manga", "baihetianxin", "百合甜心")
        assertEquals(com.example.library.SharedWorkLink.Target("js_copy_manga", "baihetianxin", "百合甜心"),
            com.example.library.SharedWorkLink.parse(android.net.Uri.parse(link)))
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link))
            .addCategory(android.content.Intent.CATEGORY_BROWSABLE).setPackage(context.packageName)
        val resolved = context.packageManager.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        assertEquals("com.example.MainActivity", resolved?.activityInfo?.name)
    }

    private fun pinch(firstLift: Int, library: Boolean = false) {
        val custom = ComicZoomState().apply {
            containerSize = Size(360f, 480f); contentSize = containerSize
        }
        val vertical = ZoomState(contentSize = Size(360f, 480f))
        compose.setContent {
            val gestures = if (library) Modifier.zoomable(vertical) else Modifier.comicZoomable(
                custom, ComicReaderConfig(longPressZoom = false), ComicGestureCallbacks({ _, _ -> }, {}, {}, {}),
            )
            Box(Modifier.fillMaxSize().testTag("page")
                .onSizeChanged { custom.contentSize = Size(it.width.toFloat(), it.height.toFloat()) }.then(gestures))
        }
        compose.onNodeWithTag("page").performTouchInput {
            down(0, Offset(width * .35f, height * .35f)); down(1, Offset(width * .65f, height * .65f))
            for (i in 1..8) {
                updatePointerTo(0, Offset(width * (.35f - i * .018f), height * (.35f - i * .018f)))
                updatePointerTo(1, Offset(width * (.65f + i * .018f), height * (.65f + i * .018f)))
                move(16)
            }
        }
        var held = Offset.Zero
        compose.runOnIdle { held = if (library) Offset(vertical.offsetX, vertical.offsetY) else Offset(custom.offsetX, custom.offsetY) }
        compose.onNodeWithTag("page").performTouchInput {
            up(firstLift); advanceEventTime(16); up(1 - firstLift)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val final = if (library) Offset(vertical.offsetX, vertical.offsetY) else Offset(custom.offsetX, custom.offsetY)
            assertTrue("Pinch must not fling after lift: held=$held final=$final", (final - held).getDistance() < 2f)
            assertTrue(if (library) vertical.scale > 1.3f else custom.scale > 1.3f)
        }
    }

    @Test fun pinchDoesNotFlingWhenOriginalFingerLiftsFirst() = pinch(0)
    @Test fun pinchDoesNotFlingWhenOriginalFingerLiftsLast() = pinch(1)
    @Test fun continuousReaderPinchDoesNotFlingWhenCentroidChanges() = pinch(0, library = true)

    @Test fun intentionalSingleFingerPanStillHasInertia() {
        val state = ComicZoomState().apply { scale = 2.5f }
        compose.setContent {
            Box(Modifier.fillMaxSize().testTag("page")
                .onSizeChanged { state.contentSize = Size(it.width.toFloat(), it.height.toFloat()) }
                .comicZoomable(state, ComicReaderConfig(longPressZoom = false), ComicGestureCallbacks({ _, _ -> }, {}, {}, {})))
        }
        compose.onNodeWithTag("page").performTouchInput {
            down(center)
            for (i in 1..8) moveTo(center + Offset(i * 10f, 0f), 16)
        }
        var held = 0f
        compose.runOnIdle { held = state.offsetX }
        compose.onNodeWithTag("page").performTouchInput { up() }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue("An intentional flick should still coast", state.offsetX > held + 5f) }
    }

    private fun bar(key: String, enabled: Boolean = true, padding: Boolean = false) {
        val state = ShelfSelectionState().apply {
            enterSelection(key); aliveKeys = setOf(key); fallbackHit = { key }
        }
        var behindTaps = 0
        var actionTaps = 0
        val sink = ShelfGestureSink().apply { onTap = { behindTaps++; state.toggle(it) } }
        compose.setContent { MaterialTheme {
            Box(Modifier.fillMaxSize().testTag("host").shelfGestures(state, 12f, sink, remember { DropSink() })) {
                MultiSelectActionBar(listOf(ShelfAction("分享", Icons.Filled.Share, { actionTaps++ }, enabled)),
                    modifier = Modifier.align(Alignment.BottomCenter).testTag("bar"))
            }
        } }
        compose.onNodeWithTag("bar").performTouchInput {
            click(if (padding) Offset(1f, height * .5f) else center)
        }
        compose.runOnIdle {
            assertEquals("The host must not also toggle the covered book", 0, behindTaps)
            assertEquals(setOf(key), state.selected.toSet())
            assertEquals(if (enabled && !padding) 1 else 0, actionTaps)
        }
    }

    @Test fun bookshelfBarActionDoesNotToggleTheBookBehindIt() = bar("1")
    @Test fun favoritesBarActionDoesNotToggleTheFavoriteBehindIt() = bar("fav::source::42")
    @Test fun disabledBarActionDoesNotLeakThrough() = bar("1", enabled = false)
    @Test fun barOuterPaddingDoesNotLeakThrough() = bar("1", padding = true)

    @Test fun categoryPickerKeepsTheMovePendingUntilItsExit() {
        val open = mutableStateOf(true)
        val events = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                if (open.value) {
                    CategoryPickerSheet(
                        listOf("默认", "目标分类"), "移动到分类",
                        onPick = { events.add("pick:$it") },
                        onDismiss = { events.add("dismiss"); open.value = false },
                        onCreate = { events.add("create:$it") },
                    )
                }
            }
        }
        compose.onNodeWithText("新建分类").performClick()
        compose.onNodeWithText("创建并放入").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("NewTestCategory")
        compose.onNodeWithText("创建并放入").performClick()
        compose.waitUntil(5000) { events.size == 2 }
        assertEquals(listOf("dismiss", "create:NewTestCategory"), events)

        compose.runOnIdle { events.clear(); open.value = true }
        compose.onNodeWithText("目标分类").performClick()
        compose.waitUntil(5000) { events.size == 2 }
        assertEquals(listOf("dismiss", "pick:目标分类"), events)
    }

    @Test fun uncoveredBooksStillRespondToLongPressAndSelectionTap() {
        val state = ShelfSelectionState().apply { aliveKeys = setOf("1"); fallbackHit = { "1" } }
        val sink = ShelfGestureSink().apply { onTap = { state.toggle(it) } }
        compose.setContent {
            Box(Modifier.fillMaxSize().testTag("host").shelfGestures(state, 12f, sink, remember { DropSink() }))
        }
        compose.onNodeWithTag("host").performTouchInput { down(center); advanceEventTime(500); up() }
        compose.runOnIdle { assertEquals(ShelfPhase.SELECTING, state.phase); assertTrue("1" in state.selected) }
        compose.onNodeWithTag("host").performTouchInput { click(center) }
        compose.runOnIdle { assertFalse("1" in state.selected) }
    }
}
