package com.example.ui.shelf

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.graphics.HardwareRendererCompat
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.DEFAULT_CATEGORY
import com.example.data.PreferencesManager
import com.example.ui.HomeScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.clearCoverFlights
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Emulator-only. Real Coil, HomeScreen and volume renderer. No Room, network or user files. */
@RunWith(AndroidJUnit4::class)
class ShelfCustomCoverDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private val prefsName = "cover_fixture_" + UUID.randomUUID()
    private val context by lazy {
        object : ContextWrapper(compose.activity) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(prefsName, mode)
        }
    }

    private fun artwork(color: Int): File {
        val file = File.createTempFile("shelf-fixture-", ".png", context.cacheDir)
        val pixels = Bitmap.createBitmap(360, 504, Bitmap.Config.ARGB_8888)
        try {
            pixels.eraseColor(color)
            file.outputStream().use { assertTrue(pixels.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { pixels.recycle() }
        return file
    }

    private fun fixture(test: (MutableState<Book>, String) -> Unit) {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.MODEL.contains("sdk", true))
        val original = artwork(Color.RED)
        val custom = artwork(Color.BLUE)
        val drawing = HardwareRendererCompat.isDrawingEnabled()
        try {
            HardwareRendererCompat.setDrawingEnabled(true)
            compose.mainClock.autoAdvance = false
            val book = mutableStateOf(Book(id = 7207, title = "云海", author = "测试",
                filePath = "", coverUri = original.path, isCoverValid = true))
            test(book, custom.path)
        } finally {
            compose.runOnUiThread { clearCoverFlights(null) }
            compose.mainClock.autoAdvance = true
            HardwareRendererCompat.setDrawingEnabled(drawing)
            original.delete()
            custom.delete()
            context.deleteSharedPreferences(prefsName)
        }
    }

    private fun frame(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun center(image: ImageBitmap?): Int? = image?.asAndroidBitmap()?.let {
        if (it.isRecycled) null else it.getPixel(it.width / 2, it.height / 2)
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun gridHeroAndFlightResolveTheSameNewVersion() = fixture { book, custom ->
        PreferencesManager(context).shelfUses3dView = false
        val today = MutableStateFlow(0L)
        val days = MutableStateFlow(0)
        var opened: Book? = null
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalContext provides context, LocalReduceMotion provides false,
                    LocalWenkuReduceMotion provides false) {
                    Box {
                        HomeScreen(
                            books = listOf(book.value), categories = listOf(CategoryEntity(1, DEFAULT_CATEGORY)),
                            onBookClick = { opened = it }, onImportClick = {}, onAddCategory = {},
                            onSettingsClick = {}, onNavigateToShelf = {}, onNavigateToStats = {},
                            todayReadSecondsFlow = today, streakDaysFlow = days,
                            onDeleteBook = {}, onMoveBook = { _, _ -> },
                        )
                        WenkuFlightOverlay(null)
                    }
                }
            }
        }
        frame(1100)
        fun grid() = compose.onNode(hasContentDescription("云海") and
            SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        fun expect(color: Int) {
            compose.waitUntil(15000) {
                frame(64)
                center(WenkuCoverSnapshots.get("7207", book.value.effectiveCoverUri)) == color
            }
        }
        expect(Color.RED)
        compose.runOnIdle { book.value = book.value.copy(customCoverUri = custom) }
        expect(Color.BLUE)
        frame(480)
        val hero = compose.onNodeWithTag("shelf_hero_face", useUnmergedTree = true).captureToImage()
        assertTrue("Hero still has the old cover", Color.blue(checkNotNull(center(hero))) > 200)
        grid().performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        repeat(10) {
            frame(32)
            compose.runOnIdle {
                assertEquals(Color.BLUE, center(WenkuFlightBridge.request?.sourceImage))
                assertEquals(custom, opened?.effectiveCoverUri)
            }
        }
        frame(1500)
        compose.runOnIdle { book.value = book.value.copy(customCoverUri = null) }
        expect(Color.RED)
    }

    @Test fun stationaryVolumeChangesSpineAndFliesWithNewPixelsThenRestores() = fixture { book, custom ->
        val fold = ShelfFold(true)
        var opened: Book? = null
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalContext provides context, LocalShelfFold provides fold,
                    LocalReduceMotion provides false, LocalWenkuReduceMotion provides false) {
                    Box {
                        ArchiveShelf(listOf(book.value), { opened = it }, initialIndex = 0,
                            showChrome = false, scopeKey = prefsName)
                        WenkuVolumeFlightOverlay()
                    }
                }
            }
        }
        fun expect(color: Int, old: Int? = null) {
            compose.waitUntil(15000) {
                frame(32)
                compose.runOnIdle {
                    val art = fold.sample?.invoke()?.singleOrNull()?.art
                    if (old != null && art != null) {
                        assertNotEquals(old, center(art.cover))
                        assertNotEquals(old, art.tint)
                    }
                    art?.tint == color && center(art.cover) == color
                }
            }
        }
        frame(900)
        expect(Color.RED)
        compose.runOnIdle { book.value = book.value.copy(customCoverUri = custom) }
        expect(Color.BLUE, Color.RED)
        compose.onNode(hasContentDescription("《云海》", substring = true))
            .performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        repeat(12) {
            frame(48)
            compose.runOnIdle {
                val art = requireNotNull(WenkuVolumeFlightBridge.request).art
                assertEquals(Color.BLUE, center(art.cover))
                assertEquals(Color.BLUE, art.tint)
            }
        }
        frame(600)
        compose.runOnIdle {
            assertEquals(custom, opened?.effectiveCoverUri)
            book.value = book.value.copy(customCoverUri = null)
        }
        expect(Color.RED, Color.BLUE)
    }
}
