package com.example.ui.components

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.graphics.HardwareRendererCompat
import com.example.R
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.DEFAULT_CATEGORY
import com.example.data.PreferencesManager
import com.example.i18n.LocalStrings
import com.example.i18n.readerStringResource
import com.example.i18n.tr
import com.example.ui.HomeScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated debug emulator only. No database, reader files, connector or network. */
@RunWith(AndroidJUnit4::class)
class W5ShelfDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
    @Test fun realShelfFoldsToGridAndBackThroughManagement() {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.MODEL.contains("sdk", true))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "w5").apply { mkdirs() }
        val prefs = PreferencesManager(context)
        val originalMode = prefs.shelfUses3dView
        val drawing = HardwareRendererCompat.isDrawingEnabled()
        val books = listOf("云海来信", "春日列车", "昼夜边界", "海岸之书", "暮色航线", "风的形状").mapIndexed { i, title ->
            Book(id = 9000 + i, title = title, author = "示例作者", filePath = "",
                contentType = if (i == 0) "COMIC" else "NOVEL", totalChapters = 12 + i,
                currentChapterIndex = 3, addedTime = 100L - i, lastReadTime = 200L - i)
        }
        val today = MutableStateFlow(0L)
        val days = MutableStateFlow(0)
        var opened = 0
        lateinit var listLabel: String
        lateinit var archiveLabel: String
        lateinit var manageLabel: String
        fun frame(ms: Long) {
            compose.mainClock.advanceTimeBy(ms)
            compose.waitForIdle()
        }
        fun screenshot(name: String) {
            val raster = compose.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
            try {
                File(dir, "shelf-" + name + ".png").outputStream().use {
                    assertTrue(raster.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                raster.recycle()
            }
        }
        fun tap(label: String) {
            compose.onAllNodesWithText(label).onFirst().assertIsDisplayed().performClick()
        }
        try {
            prefs.shelfUses3dView = true
            HardwareRendererCompat.setDrawingEnabled(true)
            compose.mainClock.autoAdvance = false
            compose.setContent {
                MyApplicationTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalReduceMotion provides false, LocalWenkuReduceMotion provides false) {
                        listLabel = LocalStrings.current.t("切换列表")
                        archiveLabel = LocalStrings.current.t("切换 3D")
                        manageLabel = readerStringResource(R.string.shelf_manage)
                        HomeScreen(
                            books = books, categories = listOf(CategoryEntity(1, DEFAULT_CATEGORY)),
                            onBookClick = { opened++ }, onAddCategory = {}, onImportClick = {},
                            onSettingsClick = {}, onNavigateToShelf = {}, onNavigateToStats = {},
                            todayReadSecondsFlow = today, streakDaysFlow = days,
                            onDeleteBook = {}, onMoveBook = { _, _ -> }, onCheckFavoriteUpdates = {},
                        )
                    }
                }
            }
            frame(1700)
            // Move the Hero above the viewport without leaving the actual LazyVerticalGrid.
            compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(1)
            frame(720)
            screenshot("01-rail")
            tap(listLabel)
            frame(96)
            compose.onNodeWithTag("shelf_fold_motion").assertExists()
            screenshot("02-flatten")
            frame(540)
            compose.onNodeWithTag("shelf_fold_motion").assertDoesNotExist()
            screenshot("03-grid")
            tap(archiveLabel)
            frame(144)
            compose.onNodeWithTag("shelf_fold_motion").assertExists()
            screenshot("04-raise")
            frame(580)
            tap(manageLabel)
            frame(112)
            compose.onNodeWithTag("shelf_fold_motion").assertExists()
            frame(600)
            compose.onNodeWithContentDescription(tr("退出多选")).assertExists()
            tap(tr("全选"))
            frame(450)
            compose.onNodeWithText(tr("取消全选")).assertExists()
            screenshot("05-manage-all")
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            frame(720)
            compose.onNodeWithContentDescription(tr("退出多选")).assertDoesNotExist()
            compose.onAllNodesWithText(listLabel).onFirst().assertExists()
            compose.onNodeWithTag("shelf_fold_motion").assertDoesNotExist()
            screenshot("06-restored")
            assertEquals(0, opened)
        } finally {
            prefs.shelfUses3dView = originalMode
            compose.mainClock.autoAdvance = true
            HardwareRendererCompat.setDrawingEnabled(drawing)
        }
    }
}
