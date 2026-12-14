package com.example.ui.wenku

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.activity.ComponentActivity
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.Coil
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.SuccessResult
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.DEFAULT_CATEGORY
import com.example.data.favorite.FavoriteEntity
import com.example.data.favorite.FavoriteItem
import com.example.ui.HomeScreen
import com.example.ui.components.DockPaneGuard
import com.example.ui.components.DockPrivacy
import com.example.ui.components.LocalDockCovers
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h1950dp-mdpi")
class ShelfCoverReturnTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun picture(color: Int): File {
        val file = File.createTempFile("rail-art", ".png", compose.activity.cacheDir)
        val bitmap = Bitmap.createBitmap(256, 384, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return file
    }

    private fun rail(title: String) =
        compose.onNode(hasContentDescription("《$title》", substring = true), useUnmergedTree = true)

    // Check the painted 3-D faces, not a successful request or the separate hero image.
    private fun facePixels(vararg titles: String): List<Int> {
        val points = titles.map { rail(it).fetchSemanticsNode().boundsInRoot.center }
        return compose.runOnIdle {
            val decor = compose.activity.window.decorView
            val frame = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            try {
                decor.draw(Canvas(frame))
                points.map { frame.getPixel(it.x.toInt(), it.y.toInt()) }
            } finally {
                frame.recycle()
            }
        }
    }

    private fun assertBothFaces() {
        compose.waitUntil(7000) {
            advance(64)
            if (!rail("红卷").isDisplayed() || !rail("蓝卷").isDisplayed()) return@waitUntil false
            val (red, blue) = facePixels("红卷", "蓝卷")
            Color.red(red) - Color.blue(red) > 120 && Color.blue(blue) - Color.red(blue) > 120
        }
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun bothRailsDecodeWhileAwayAndReappearAfterPrivacyEvictionFromMemoryWithoutTouch() {
        val red = picture(Color.RED)
        val blue = picture(Color.BLUE)
        val remote = "https://fixture.invalid/blue.png"
        val books = listOf(Book(51, "红卷", filePath = "local.epub", coverUri = "file://" + red.path, isCoverValid = true))
        val favorites = listOf(FavoriteItem(FavoriteEntity("source", "b", "蓝卷", coverUrl = remote)))
        val localGate = CompletableDeferred<Unit>()
        val favoriteGate = CompletableDeferred<Unit>()
        val started = ConcurrentLinkedQueue<String>()
        val results = ConcurrentLinkedQueue<Pair<String, DataSource>>()
        val prior = Coil.imageLoader(compose.activity)
        val loader = ImageLoader.Builder(compose.activity).components {
            add(Interceptor { chain ->
                val model = chain.request.data
                val file = when {
                    model == remote -> blue
                    model.toString().endsWith(red.name) -> red
                    else -> error("Unexpected image model")
                }
                started += file.name
                (if (file == blue) favoriteGate else localGate).await()
                // Real decoder and Coil memory cache, with a synthetic file in place of network I/O.
                val request = chain.request.newBuilder().data(file)
                    .memoryCacheKey("test-${file.name}-${chain.size}").build()
                val result = chain.proceed(request)
                if (result is SuccessResult) results += file.name to result.dataSource
                result
            })
        }.build()
        Coil.setImageLoader(loader)
        try {
            val today = MutableStateFlow(0L)
            val days = MutableStateFlow(1)
            var tab by mutableIntStateOf(2)
            var locked by mutableStateOf(false)
            compose.mainClock.autoAdvance = false
            compose.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalRenderQuality provides RenderQuality.LOW, LocalReduceMotion provides true) {
                        val holder = rememberSaveableStateHolder()
                        val privacy = DockPrivacy(true, setOf(DEFAULT_CATEGORY), if (locked) emptySet() else setOf(1),
                            favoritesProtected = true, favoritesUnlocked = !locked, shield = locked)
                        WenkuPlaneTabSwitcher(tab, Modifier.fillMaxSize(), { from, to -> to - from }) { page ->
                            DockPaneGuard(tab == page, privacy, "page$page") {
                                holder.SaveableStateProvider(page) {
                                    if (page == 2) {
                                        val covers = LocalDockCovers.current
                                        HomeScreen(
                                            books = covers.shelf(books), favoriteItems = covers.favorites(favorites),
                                            categories = listOf(CategoryEntity(1, DEFAULT_CATEGORY, true)),
                                            onBookClick = {}, onImportClick = {}, onAddCategory = {},
                                            onSettingsClick = {}, onNavigateToShelf = {}, onNavigateToStats = {},
                                            todayReadSecondsFlow = today, streakDaysFlow = days,
                                            onDeleteBook = {}, onMoveBook = { _, _ -> },
                                            privacyModeEnabled = privacy.enabled, protectedCategoryNames = privacy.names,
                                            unlockedCategoryIds = privacy.unlocked, favoritesProtected = true,
                                            favoritesUnlocked = privacy.favoritesUnlocked,
                                        )
                                    } else Box(Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                }
            }
            advance(920)
            compose.onNodeWithText("我的书架").assertIsDisplayed()
            compose.onNodeWithText("我喜欢的").assertIsDisplayed()
            compose.waitUntil(5500) {
                advance(48)
                red.name in started && blue.name in started
            }
            compose.runOnIdle { tab = 1 }
            advance(480)
            localGate.complete(Unit)
            compose.waitUntil(5000) { advance(64); (red.name to DataSource.DISK) in results }
            advance(320)
            favoriteGate.complete(Unit)
            compose.waitUntil(5000) { advance(64); (blue.name to DataSource.DISK) in results }
            advance(128)
            compose.runOnIdle { tab = 2 }
            advance(550)
            assertBothFaces()
            compose.runOnIdle { tab = 1 }
            advance(112)
            compose.runOnIdle { tab = 2 }
            advance(96)
            assertBothFaces()
            compose.runOnIdle { tab = 1; locked = true }
            advance(540)
            compose.runOnIdle { tab = 2 }
            advance(540)
            rail("红卷").assertDoesNotExist()
            rail("蓝卷").assertDoesNotExist()
            results.clear()
            compose.runOnIdle { locked = false }
            advance(500)
            assertBothFaces()
            for (file in listOf(red, blue)) {
                assertTrue("Expected warm Coil return: $results", (file.name to DataSource.MEMORY_CACHE) in results)
            }
        } finally {
            localGate.complete(Unit)
            favoriteGate.complete(Unit)
            Coil.setImageLoader(prior)
            loader.shutdown()
            red.delete()
            blue.delete()
        }
    }

    @Test fun aSlowNeighbourDoesNotHideTheCompletedCoverDuringAStationaryReturn() {
        val fold = ShelfFold(true)
        val books = List(2) { Book(64 + it, "独立$it", filePath = "", coverUri = "https://fixture.invalid/$it") }
        val load = CompletableDeferred<Unit>()
        val waiting = CountDownLatch(1)
        val finish = CountDownLatch(1)
        // Block only the worker copy of the second drawable. The first image is already
        // in the store; cancellation at this point used to leave the whole batch invisible.
        val delayed = object : ColorDrawable(Color.GREEN) {
            override fun getConstantState() = object : Drawable.ConstantState() {
                override fun getChangingConfigurations() = 0
                override fun newDrawable(): Drawable = object : ColorDrawable(Color.GREEN) {
                    override fun draw(canvas: Canvas) {
                        waiting.countDown()
                        finish.await(12, TimeUnit.SECONDS)
                        super.draw(canvas)
                    }
                }
            }
        }
        val prior = Coil.imageLoader(compose.activity)
        val loader = ImageLoader.Builder(compose.activity).components {
            add(Interceptor { chain ->
                load.await()
                val drawable = if (chain.request.data == books.first().coverUri) ColorDrawable(Color.RED) else delayed
                SuccessResult(drawable, chain.request, DataSource.MEMORY_CACHE)
            })
        }.build()
        Coil.setImageLoader(loader)
        try {
            var tab by mutableIntStateOf(2)
            compose.mainClock.autoAdvance = false
            compose.setContent {
                MaterialTheme {
                    WenkuPlaneTabSwitcher(tab, Modifier.fillMaxSize(), { from, to -> to - from }) { page ->
                        if (page == 2) CompositionLocalProvider(LocalShelfFold provides fold) {
                            ArchiveShelf(books, {}, scopeKey = "synthetic-delay", initialIndex = 0, showChrome = false)
                        } else Box(Modifier.fillMaxSize())
                    }
                }
            }
            fun covers() = compose.runOnIdle {
                fold.sample?.invoke().orEmpty().mapNotNull { it.art.cover?.asAndroidBitmap()?.getPixel(50, 50) }
            }
            advance(920)
            compose.waitUntil(5500) { advance(64); covers().size == 2 }
            compose.runOnIdle { tab = 1 }
            advance(720)
            compose.runOnIdle { tab = 2 }
            advance(720)
            load.complete(Unit)
            compose.waitUntil(5500) { advance(32); waiting.count == 0L }
            advance(320)
            val face = facePixels("独立0").single()
            assertTrue("The foreground must paint before its slow neighbour", Color.red(face) - Color.blue(face) > 120)
            assertTrue("The fold must use the same completed raster", Color.RED in covers())
            finish.countDown()
            compose.waitUntil(5500) { advance(64); covers().containsAll(listOf(Color.GREEN, Color.RED)) }
        } finally {
            load.complete(Unit)
            finish.countDown()
            Coil.setImageLoader(prior)
            loader.shutdown()
        }
    }
}
