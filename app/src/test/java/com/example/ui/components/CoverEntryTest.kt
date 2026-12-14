package com.example.ui.components

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import coil.imageLoader
import coil.request.ImageRequest
import com.example.data.favorite.FavoriteEntity
import com.example.data.favorite.FavoriteItem
import com.example.discover.DiscoverCard
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverLayout
import com.example.discover.DiscoverWork
import com.example.download.DownloadState
import com.example.library.NovelDetailSheet
import com.example.source.SearchBook
import com.example.ui.favorite.FavoriteCard
import androidx.activity.ComponentActivity
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.DEFAULT_CATEGORY
import com.example.ui.HomeScreen
import com.example.ui.shelf.CategoryPill
import com.example.ui.shelf.ShelfSelectionState
import com.example.ui.shelf.ShelfSelectionHost
import com.example.ui.shelf.ShelfPhase
import com.example.ui.shelf.dropTargetOfCategory
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.reader.coverGalleryDestination
import com.example.ui.reader.openCoverGallery
import com.example.ui.wenku.*
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h1300dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val books = List(4) { index ->
        Book(id = 101 + index, title = "旅途" + index, filePath = "", contentType = "COMIC",
            addedTime = 10L - index, lastReadTime = 1000L - index)
    }
    private var locked by mutableStateOf(false)
    private val opens = mutableListOf<Int>()
    @After fun cleanup() = clearCoverFlights(null)

    @OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
    private fun home(reduced: Boolean = false) {
        val today = MutableStateFlow(0L)
        val days = MutableStateFlow(1)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides reduced) {
                MaterialTheme {
                    HomeScreen(
                        books = books, categories = listOf(CategoryEntity(1, DEFAULT_CATEGORY, locked)),
                        onBookClick = { opens.add(it.id) }, onImportClick = {}, onAddCategory = {},
                        onSettingsClick = {}, onNavigateToShelf = {}, onNavigateToStats = {},
                        todayReadSecondsFlow = today, streakDaysFlow = days,
                        onDeleteBook = {}, onMoveBook = { _, _ -> },
                        privacyModeEnabled = true,
                        protectedCategoryNames = if (locked) setOf(DEFAULT_CATEGORY) else emptySet(),
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
    }

    @Test fun bothHeroActionsUseTheMeasuredFaceAndRelockCancelsTheFlight() {
        home()
        val face = compose.onNodeWithTag("shelf_hero_face", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("shelf_hero_card").performClick()
        compose.mainClock.advanceTimeBy(128)
        compose.runOnIdle {
            val request = checkNotNull(WenkuFlightBridge.request)
            assertEquals("101", request.bookKey)
            assertEquals(face.left, request.sourceBounds.left, 1f)
            assertEquals(face.width, request.sourceBounds.width, 1f)
            assertEquals(face.height, request.sourceBounds.height, 1f)
            assertEquals(6.dp, request.sourceRadius)
            WenkuFlightBridge.cancel()
        }
        compose.onNodeWithText("继续阅读").performClick()
        compose.mainClock.advanceTimeBy(128)
        compose.runOnIdle {
            assertEquals(listOf(101, 101), opens)
            assertEquals("101", WenkuFlightBridge.request?.bookKey)
            locked = true
        }
        compose.mainClock.advanceTimeBy(80)
        compose.onNodeWithTag("shelf_hero_card").assertDoesNotExist()
        compose.runOnIdle { assertNull(WenkuFlightBridge.request) }
    }

    @Test fun togglingOrEnteringManageStartsARealFoldWhichRelockRemoves() {
        home()
        compose.onAllNodesWithText("切换列表").onFirst().performClick()
        compose.mainClock.advanceTimeBy(128)
        compose.onNodeWithTag("shelf_fold_motion").assertExists()
        compose.mainClock.advanceTimeBy(480)
        compose.onNodeWithTag("shelf_fold_motion").assertDoesNotExist()
        compose.onAllNodesWithText("切换 3D").onFirst().performClick()
        compose.mainClock.advanceTimeBy(128)
        compose.onNodeWithTag("shelf_fold_motion").assertExists()
        compose.mainClock.advanceTimeBy(480)
        compose.onAllNodesWithText("管理").onFirst().performClick()
        compose.mainClock.advanceTimeBy(128)
        compose.onNodeWithTag("shelf_fold_motion").assertExists()
        compose.runOnIdle { locked = true }
        compose.mainClock.advanceTimeBy(80)
        compose.onNodeWithTag("shelf_fold_motion").assertDoesNotExist()
        compose.onNodeWithTag("shelf_hero_card").assertDoesNotExist()
    }

    @Test fun reducedMotionKeepsHeroAndViewSwitchUsableWithoutAFlight() {
        home(reduced = true)
        compose.onNodeWithTag("shelf_hero_card").performClick()
        compose.mainClock.advanceTimeBy(96)
        compose.runOnIdle {
            assertEquals(listOf(101), opens)
            assertNull(WenkuFlightBridge.request)
        }
        compose.onAllNodesWithText("切换列表").onFirst().performClick()
        compose.mainClock.advanceTimeBy(96)
        compose.onAllNodesWithText("切换 3D").onFirst().assertExists()
        compose.onNodeWithTag("shelf_fold_motion").assertDoesNotExist()
    }

    @Test fun selectedRailComicAndFavoriteLiftTheirOwnRasterAndKeepTheCallback() {
        val fold = ShelfFold(true)
        val host = CatalogFlights()
        var favorite by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalShelfFold provides fold, LocalCatalogFlights provides host) {
                    Box(Modifier.fillMaxSize()) {
                        ArchiveShelf(
                            books = books, onBookClick = { opens.add(it.id) },
                            scopeKey = "synthetic-archive", initialIndex = 0,
                            showChrome = false, modifier = Modifier.fillMaxWidth(),
                            catalogKey = if (favorite) ({ _ -> "fixture" to "same-id" }) else null,
                        )
                        WenkuVolumeFlightOverlay()
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(900)
        compose.waitUntil(7500) {
            compose.mainClock.advanceTimeBy(48)
            compose.runOnIdle { fold.sample?.invoke()?.any { it.art.id == 101 && it.art.cover != null } == true }
        }
        val selected = compose.onNode(hasContentDescription("《旅途0》", substring = true))
        selected.performClick()
        compose.mainClock.advanceTimeBy(80)
        compose.runOnIdle {
            assertTrue(WenkuVolumeFlightBridge.isOpening("101"))
            assertTrue(opens.isEmpty())
        }
        compose.mainClock.advanceTimeBy(1000)
        compose.runOnIdle {
            assertEquals(listOf(101), opens)
            assertTrue(WenkuVolumeFlightBridge.canReturn("101"))
            favorite = true
        }
        compose.mainClock.advanceTimeBy(120)
        selected.performClick()
        compose.mainClock.advanceTimeBy(96)
        compose.runOnIdle {
            val request = checkNotNull(host.request)
            assertTrue(request.matches("fixture", "same-id"))
            assertEquals(101, request.volume?.art?.id)
            assertEquals(listOf(101, 101), opens)
            assertFalse(WenkuVolumeFlightBridge.canReturn("101"))
        }
    }

    @Test fun actualPickupAndDropPulsesOnlyItsCategoryOnceAtContact() {
        val state = ShelfSelectionState().apply { enterSelection("5") }
        val target = dropTargetOfCategory("归档")
        val drops = mutableListOf<Pair<List<String>, String>>()
        val contacts = mutableListOf<Long>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                ShelfSelectionHost(
                    state = state, categories = listOf("原位", "归档"), currentCategory = "原位",
                    showFavoriteTarget = false, onDropToCategory = { keys, name -> drops.add(keys to name) },
                    onDropToFavorite = {}, onCreateCategoryThenDrop = {}, onTapItem = {},
                    scrollBy = { 0f }, coverOf = {}, aliveKeys = setOf("5"),
                    modifier = Modifier.fillMaxSize().testTag("host"),
                ) { bounds ->
                    Box(Modifier.offset(28.dp, 352.dp).size(90.dp, 126.dp)
                        .then(bounds("5")).then(state.coverBoundsModifier("5")).testTag("item"))
                    CategoryPill(
                        name = "归档", selected = false, onClick = {}, dropPulse = state.pulseFor(target),
                        modifier = Modifier.offset(152.dp, 180.dp).then(state.dropTargetModifier(target)).testTag("target"),
                    )
                    LaunchedEffect(state) {
                        snapshotFlow { state.pulseFor(target) }.collect { if (it > 0L) contacts.add(it) }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)
        val host = compose.onNodeWithTag("host")
        val origin = host.fetchSemanticsNode().boundsInRoot.topLeft
        val item = compose.onNodeWithTag("item").fetchSemanticsNode().boundsInRoot.center - origin
        val pill = compose.onNodeWithTag("target").fetchSemanticsNode().boundsInRoot.center - origin
        host.performTouchInput { down(item) }
        compose.mainClock.advanceTimeBy(320)
        compose.runOnIdle { assertEquals(ShelfPhase.DRAGGING, state.phase) }
        host.performTouchInput { moveTo(pill); up() }
        compose.mainClock.advanceTimeBy(80)
        compose.runOnIdle {
            assertEquals(listOf(listOf("5") to "归档"), drops)
            assertTrue(contacts.isEmpty())
        }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle {
            assertEquals(1, contacts.size)
            assertEquals(contacts.single(), state.pulseFor(target))
            assertEquals(0L, state.pulseFor(dropTargetOfCategory("原位")))
        }
        compose.mainClock.advanceTimeBy(650)
        compose.runOnIdle {
            assertNull(state.pulseTarget)
            assertEquals(1, contacts.size)
        }
    }

    @Test fun allDiscoverShapesAndStandaloneFavoriteUseTheirDisplayedEditorialArt() {
        val book = SearchBook("synthetic-id", "orion", "航迹", "示例作者")
        val work = DiscoverWork("orion::synthetic-id", listOf(DiscoverEntry(book)), 1.0)
        val host = CatalogFlights()
        val requests = LruCache<String, ImageRequest>(2)
        val anchor = CatalogAnchor()
        var layout by mutableStateOf<DiscoverLayout?>(DiscoverLayout.LIST)
        var favImage: ImageBitmap? = null
        var count = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalCatalogFlights provides host) {
                    val mode = layout
                    if (mode != null) {
                        DiscoverCard(
                            work, DiscoverDimension.UPDATES, mode, rank = null, followed = false,
                            unread = false, reverseColors = false,
                            onClick = { host.launch(book.sourceId, book.id, anchor); count++ },
                            onFollow = {}, onBlock = {}, onMenu = {}, menuActive = false, sourceLabel = { it },
                            entryIndex = 0, coverSource = null, coverRequests = requests, coverResumeCount = 0,
                            coverAnchor = anchor,
                        )
                    } else {
                        FavoriteCard(
                            item = FavoriteItem(FavoriteEntity("lyra", "synthetic-id", "收藏航迹")),
                            modifier = Modifier.size(168.dp, 310.dp).testTag("favorite"),
                            onClick = { count++ }, onCoverImage = { favImage = it },
                        )
                    }
                }
            }
        }
        for (mode in listOf(DiscoverLayout.LIST, DiscoverLayout.GRID, DiscoverLayout.LARGE)) {
            compose.runOnIdle { layout = mode }
            compose.mainClock.advanceTimeBy(600)
            compose.waitUntil(5000) {
                compose.mainClock.advanceTimeBy(48)
                compose.runOnIdle { anchor.image != null && anchor.coordinates?.isAttached == true }
            }
            compose.onNodeWithText("航迹").performClick()
            compose.runOnIdle {
                val flight = checkNotNull(host.request)
                assertEquals(anchor.coordinates?.fullCoverBounds(), flight.source.bounds)
                assertSame(anchor.image, flight.source.image)
                assertTrue(flight.matches("orion", "synthetic-id"))
                host.reset()
                anchor.image = null
            }
        }
        compose.runOnIdle { layout = null }
        compose.waitUntil(5000) {
            compose.mainClock.advanceTimeBy(48)
            compose.runOnIdle { favImage != null }
        }
        compose.onNodeWithTag("favorite").performClick()
        compose.runOnIdle {
            val flight = checkNotNull(host.request)
            assertTrue(flight.matches("lyra", "synthetic-id"))
            assertSame(favImage, flight.source.image)
            assertEquals(4, count)
        }
    }

    @Test fun novelDialogConsumesOnlyItsTokenAndCannotReturnAfterRelock() {
        val book = SearchBook("synthetic-id", "orion", "航迹", "示例作者")
        val loader = compose.activity.imageLoader
        val host = CatalogFlights()
        host.launch(book.sourceId, book.id, Rect(24f, 140f, 125f, 282f), ImageBitmap(96, 144))
        val flight = checkNotNull(host.request)
        var visible by mutableStateOf(true)
        var unrelated by mutableStateOf(false)
        var leakedProvider = false
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalCatalogFlights provides host) {
                    if (visible) NovelDetailSheet(
                        book, "本地", loader, loading = false, error = null, state = DownloadState.Idle,
                        onDismiss = { visible = false }, onDownload = {}, onRead = {}, onPause = {},
                        onResume = {}, onCancel = {}, onOpenCatalog = {},
                    )
                    if (unrelated) WenkuSheetDialog(onDismissRequest = {}) {
                        val overlay = LocalCatalogDialogOverlay.current
                        SideEffect { leakedProvider = overlay != null }
                        Box(Modifier.size(48.dp).testTag("unrelated"))
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(144)
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(flight.dialog)
            assertNotNull(flight.target)
            unrelated = true
        }
        compose.mainClock.advanceTimeBy(104)
        compose.onNodeWithTag("unrelated").assertExists()
        compose.runOnIdle {
            assertFalse(leakedProvider)
            clearCoverFlights(host)
            unrelated = false
        }
        compose.mainClock.advanceTimeBy(520)
        compose.onNodeWithContentDescription("关闭小说详情").performClick()
        compose.mainClock.advanceTimeBy(750)
        compose.runOnIdle {
            assertFalse(visible)
            assertNull(host.request)
            assertFalse(host.reverse(book.sourceId, book.id, flight.token))
        }
    }

    @Test fun galleryRouteShortPullRestoresAndLongPullReturnsToOriginalFrame() {
        val pixels = Bitmap.createBitmap(96, 144, Bitmap.Config.ARGB_8888)
        pixels.eraseColor(0xffce7263.toInt())
        val file = File(compose.activity.cacheDir, "synthetic-cover.png")
        file.outputStream().use { stream -> assertTrue(pixels.compress(Bitmap.CompressFormat.PNG, 100, stream)) }
        val url = Uri.fromFile(file).toString()
        lateinit var flights: CatalogFlights
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                CatalogCoverHost {
                    val nav = rememberNavController()
                    flights = checkNotNull(LocalCatalogFlights.current)
                    NavHost(
                        nav, startDestination = "detail",
                        enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
                    ) {
                        composable("detail") {
                            val face = remember { CatalogAnchor().apply { image = pixels.asImageBitmap() } }
                            Box(Modifier.size(96.dp, 144.dp).testTag("open_cover")
                                .catalogCoverMotion("fixture", "5", face)
                                .clickable {
                                    flights.startGallery(url, "fixture", "5", face)
                                    nav.openCoverGallery(url, "旅途", "示例封面")
                                })
                        }
                        coverGalleryDestination(nav)
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(120)
        val source = compose.onNodeWithTag("open_cover").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("open_cover").performClick()
        compose.mainClock.advanceTimeBy(880)
        compose.runOnIdle {
            val gallery = checkNotNull(flights.gallery)
            assertEquals(source, gallery.source.bounds)
            assertNotNull(gallery.target)
            assertFalse(gallery.moving)
        }
        val image = compose.onNodeWithContentDescription("示例封面")
        image.performTouchInput { swipe(center, center + Offset(0f, 55f), 450L) }
        compose.mainClock.advanceTimeBy(560)
        compose.runOnIdle { assertFalse(checkNotNull(flights.gallery).returning) }
        image.performTouchInput { swipe(center, center + Offset(0f, 255f), 190L) }
        compose.mainClock.advanceTimeBy(48)
        compose.runOnIdle {
            val gallery = checkNotNull(flights.gallery)
            assertTrue(gallery.returning)
            assertEquals(source, gallery.source.bounds)
            assertTrue(gallery.velocity > 0f)
        }
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithTag("open_cover").assertExists()
        compose.runOnIdle { assertNull(flights.gallery) }
    }
}
