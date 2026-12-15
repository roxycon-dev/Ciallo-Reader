package com.example.library

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.i18n.tr
import com.example.source.*
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Run on a disposable test device. Only the local fixture receives a search. */
@RunWith(AndroidJUnit4::class)
class AggregateNovelCardsDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun allNovelsKeepsTitlesReadableAndOpensDetails() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = ViewModelStore()
        lateinit var vm: LibraryViewModel
        compose.runOnUiThread { vm = LibraryViewModel(app); store.put("aggregate-cards", vm) }
        compose.waitUntil(30_000) { vm.sourcesReady.value }
        val manager = vm.sourceManager
        val active = vm.currentSource.value?.id
        val enabled = manager.availableSources.value.filter { it.isNovelSource }
        val multi = vm.multiLanguageSearch.value
        val details = AtomicInteger()
        val source = object : BookSource {
            override val id = "fixture-novels"
            override val name = "SF 轻小说"
            override val capabilities = SourceCapabilities(supportEbook = true)
            val books = List(8) { i ->
                SearchBook("novel-$i", id,
                    if (i % 2 == 0) "月光下的长街与一封未寄出的信 $i" else "Moonlight: Letters from the Long Winter $i",
                    "样本作者", format = "epub",
                    novelInfo = NovelInfo(translation = if (i % 2 == 0) "中文原创" else "English"))
            }
            override suspend fun search(keyword: String) = SourceResult.Success(books)
            override suspend fun getDetail(bookId: String): SourceResult<SearchBook> {
                details.incrementAndGet()
                return SourceResult.Success(books.first { it.id == bookId })
            }
            override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> = error("No download")
            override suspend fun isLoggedIn() = true
            override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
            override suspend fun logout() = Unit
        }
        try {
            manager.registerSource(source)
            enabled.forEach { manager.setSourceEnabled(it.id, false) }
            assertEquals(listOf(source.id), manager.availableSources.value.filter { it.isNovelSource }.map { it.id })
            compose.runOnUiThread {
                vm.hasSeenWelcome.value = true
                vm.setMultiLanguageSearch(false)
                vm.setAggregateMode(true)
                vm.setAggregateKind("novel")
            }
            compose.setContent { MyApplicationTheme { LibraryScreen(vm, onBookImported = {}) } }
            compose.onNodeWithTag("library_query").performTextReplacement("月光")
            compose.onNodeWithTag("library_submit").performTouchInput { click() }
            compose.waitUntil(15_000) { (vm.uiState.value as? LibraryUiState.AggregateResults)?.running == false }
            compose.onNodeWithTag("aggregate_header_" + source.id).assertIsDisplayed()
            compose.waitForIdle()

            val grid = compose.onNodeWithTag("aggregate_grid").getUnclippedBoundsInRoot()
            val config = compose.activity.resources.configuration
            val screenshot = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            try {
                File(app.cacheDir, "aggregate-novels.png").outputStream().use {
                    assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                screenshot.recycle()
            }

            fun title(i: Int) = compose.onNodeWithText(source.books[i].title, useUnmergedTree = true)
            val first = title(0).getUnclippedBoundsInRoot()
            val second = title(1).getUnclippedBoundsInRoot()
            val pane = (grid.right - grid.left).value
            assertTrue("Pane ${pane}dp: insufficient title width $first", (first.right - first.left).value >= 120f)
            if (pane < 700f) {
                assertEquals(first.left.value, second.left.value, 1f)
                assertTrue(first.bottom < second.top)
            } else if (config.fontScale <= 1.25f) {
                assertTrue(first.right < second.left)
            }
            for (label in listOf("中文原创", "EPUB", tr("查看详情 · 整本下载"))) {
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onAllNodesWithText(label, useUnmergedTree = true).onFirst()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                val allowedLines = if (label == tr("查看详情 · 整本下载") && config.fontScale > 1.25f) 2 else 1
                assertTrue("$label uses ${layout.lineCount} lines", layout.lineCount <= allowedLines)
                assertEquals(label, label.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
            }
            title(0).performTouchInput { click() }
            compose.waitUntil(10_000) { details.get() > 0 }
        } finally {
            compose.runOnUiThread { compose.activity.setContent {} }
            enabled.forEach { manager.setSourceEnabled(it.id, true) }
            active?.let { manager.setActiveSource(it) }
            manager.unregisterSource(source.id)
            compose.runOnUiThread { vm.setMultiLanguageSearch(multi); store.clear() }
        }
    }
}
