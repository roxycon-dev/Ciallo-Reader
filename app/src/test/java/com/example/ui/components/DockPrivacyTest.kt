package com.example.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.favorite.FavoriteEntity
import com.example.data.favorite.FavoriteItem
import com.example.source.SearchBook
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.WenkuPlaneDrag
import com.example.ui.wenku.WenkuPlaneTabSwitcher
import com.example.ui.wenku.awaitPaneSelection
import com.example.ui.wenku.rememberWenkuPlaneDrag
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
@OptIn(ExperimentalRoborazziApi::class)
class DockPrivacyTest {
    @get:Rule val compose = createComposeRule()

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun reLockBeforeOrDuringADragEvictsTheOldCoverAndUnmergedCategoryName() {
        val enabled = MutableStateFlow(true)
        val names = MutableStateFlow(setOf("SECRET-CATEGORY"))
        val category = mutableStateOf(listOf(CategoryEntity(7, "SECRET-CATEGORY", isProtected = true)))
        val unlocked = MutableStateFlow(setOf(7))
        val protection = MutableStateFlow(true)
        val favorites = MutableStateFlow(true)
        val selected = mutableIntStateOf(0)
        val tabs = listOf(AppTabItem("Shelf", Icons.Default.Home), AppTabItem("Stats", Icons.Default.Home))
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                    val access = rememberDockPrivacy(category.value, enabled, names, unlocked, protection, favorites)
                    val drag = rememberWenkuPlaneDrag(listOf(0, 1))
                    val holder = rememberSaveableStateHolder()
                    Box(Modifier.fillMaxSize()) {
                        WenkuPlaneTabSwitcher(
                            selected.intValue, Modifier.fillMaxWidth().height(240.dp).testTag("privacy-plane"),
                            direction = { a, b -> b - a }, drag = drag,
                        ) { page ->
                            DockPaneGuard(page == selected.intValue, access, tabs[page].label) {
                                holder.SaveableStateProvider(page) {
                                    if (page == 0) {
                                        Box(Modifier.fillMaxSize().background(Color.Red)) { Text("SECRET-CATEGORY") }
                                    } else Box(Modifier.fillMaxSize().background(Color.Blue))
                                }
                            }
                        }
                        AppBottomTabBar(tabs, selected.intValue, { selected.intValue = it },
                            Modifier.align(Alignment.BottomCenter), planeDrag = drag)
                    }
                }
            }
        }
        fun checkFrame(visible: Boolean) {
            val node = compose.onNodeWithText("SECRET-CATEGORY", useUnmergedTree = true)
            if (visible) node.assertExists() else node.assertDoesNotExist()
            compose.onNodeWithText("SECRET-CATEGORY").assertDoesNotExist()
            val file = File("build/reports/driven-dock/preview-$visible.png").apply { parentFile?.mkdirs() }
            compose.onNodeWithTag("privacy-plane").captureRoboImage(file.absolutePath,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            val image = requireNotNull(BitmapFactory.decodeFile(file.absolutePath))
            try {
                val colors = IntArray(image.width * image.height)
                image.getPixels(colors, 0, image.width, 0, 0, image.width, image.height)
                val red = colors.count { it == android.graphics.Color.RED }
                if (visible) assertTrue("Unlocked test cover must first be visible", red > colors.size / 4)
                else assertEquals("No old cover pixels, including at the cut edge", 0, red)
            } finally { image.recycle() }
        }
        compose.onNodeWithText("SECRET-CATEGORY").assertIsDisplayed()
        compose.onNodeWithContentDescription("Stats").performClick()
        val dock = compose.onNodeWithTag("app_tab_bar_surface")
        fun hold() = dock.performTouchInput {
            down(Offset(width * .75f, centerY))
            moveTo(Offset(width * .50f, centerY))
        }
        hold()
        checkFrame(true)
        compose.runOnIdle { unlocked.value = emptySet() }
        checkFrame(false)
        dock.performTouchInput { cancel() }
        // The category collector releases first; the row is still protected.
        compose.runOnIdle { names.value = emptySet() }
        hold()
        checkFrame(false)
        compose.runOnIdle { category.value = listOf(CategoryEntity(7, "Public", false)) }
        checkFrame(true)
        compose.runOnIdle { favorites.value = false }
        checkFrame(false)
        dock.performTouchInput { cancel() }
        compose.runOnIdle { assertEquals(1, selected.intValue) }
    }

    @Test fun coldMediaProjectionPreservesLocalThumbnailsAndResetsOnlyOnEviction() {
        val tab = mutableIntStateOf(0)
        val locked = mutableStateOf(false)
        val online = "https://example.invalid/unrequested"
        val local = "/cache/test-thumb.jpg"
        val book = Book(1, "A", "Author", "/test", coverUri = online)
        val localBook = book.copy(id = 2, coverUri = local)
        val shelf = listOf(book, localBook)
        val favorite = FavoriteItem(FavoriteEntity("local", "1", "A", coverUrl = online, localThumbPath = local))
        val favorites = listOf(favorite)
        val records = mapOf(1 to online, 2 to local, 3 to "content://fixture/thumb")
        val search = SearchBook("1", "local", "A", "Author", cover = online)
        var policy: DockCovers? = null
        compose.setContent {
            MyApplicationTheme {
                val privacy = DockPrivacy(true, emptySet(), emptySet(), true, !locked.value, locked.value)
                DockPaneGuard(tab.intValue == 1, privacy, "Shelf") {
                    val current = LocalDockCovers.current
                    DisposableEffect(current) {
                        policy = current
                        onDispose { policy = null }
                    }
                }
            }
        }
        compose.runOnIdle {
            val cold = requireNotNull(policy)
            assertEquals(DockCovers.LocalOnly, cold)
            assertNull(cold.shelf(shelf)[0].coverUri)
            assertSame(localBook, cold.shelf(shelf)[1])
            assertNull(cold.favorites(favorites).single().favorite.coverUrl)
            assertEquals(local, cold.favorites(favorites).single().favorite.localThumbPath)
            assertNull(cold.shelf(listOf(book.copy(customCoverUri = online))).single().effectiveCoverUri)
            assertEquals(local, cold.shelf(listOf(book.copy(customCoverUri = local))).single().effectiveCoverUri)
            val bad = favorite.copy(favorite = favorite.favorite.copy(customCoverPath = online))
            assertEquals(local, cold.favorites(listOf(bad)).single().favorite.effectiveCoverPath)
            val good = favorite.copy(favorite = favorite.favorite.copy(customCoverPath = "/private/my.jpg"))
            assertEquals("/private/my.jpg", cold.favorites(listOf(good)).single().favorite.effectiveCoverPath)
            assertEquals(records - 1, cold.records(records))
            assertNull(cold.search(search).cover)
            assertNull(cold.search(search.copy(cover = "//example.invalid/image")).cover)
            assertEquals(online, favorite.favorite.coverUrl)
            assertEquals(online, book.coverUri)
            tab.intValue = 1
        }
        compose.runOnIdle {
            val actual = requireNotNull(policy)
            assertSame(search, actual.search(search))
            assertSame(shelf, actual.shelf(shelf))
            assertSame(favorites, actual.favorites(favorites))
            assertSame(records, actual.records(records))
            tab.intValue = 0
        }
        compose.runOnIdle { assertEquals(DockCovers.Normal, policy); locked.value = true }
        compose.runOnIdle { assertNull(policy); locked.value = false }
        compose.runOnIdle { assertEquals(DockCovers.LocalOnly, policy); tab.intValue = 1 }
        compose.runOnIdle { assertEquals(DockCovers.Normal, policy) }
    }

    @Test fun supersededWorkDoesNotRunOnPreviewOrRepeatAfterResume() {
        val selected = mutableIntStateOf(0)
        val key = mutableIntStateOf(1)
        val calls = mutableListOf<Int>()
        lateinit var drag: WenkuPlaneDrag<Int>
        compose.setContent {
            MyApplicationTheme {
                drag = rememberWenkuPlaneDrag(listOf(0, 1))
                WenkuPlaneTabSwitcher(selected.intValue, Modifier.fillMaxSize(), { a, b -> b - a }, drag) { tab ->
                    if (tab == 1) {
                        val current = key.intValue
                        val lifecycle = LocalLifecycleOwner.current.lifecycle
                        LaunchedEffect(current, lifecycle) {
                            lifecycle.awaitPaneSelection()
                            calls += current
                        }
                    }
                    Spacer(Modifier.fillMaxSize())
                }
            }
        }
        compose.runOnIdle { drag.move(.7f, 1) }
        compose.runOnIdle { assertTrue(calls.isEmpty()); key.intValue = 2 }
        compose.runOnIdle { drag.release(0f) }
        compose.runOnIdle { assertTrue(calls.isEmpty()); selected.intValue = 1 }
        compose.runOnIdle { assertEquals(listOf(2), calls); selected.intValue = 0 }
        compose.runOnIdle { selected.intValue = 1 }
        compose.runOnIdle { assertEquals(listOf(2), calls) }
    }
}
