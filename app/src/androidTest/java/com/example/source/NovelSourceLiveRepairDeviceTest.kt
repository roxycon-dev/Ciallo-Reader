package com.example.source

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.library.LibraryScreen
import com.example.library.LibraryUiState
import com.example.library.LibraryViewModel
import com.example.source.impl.PublicNovelSite
import com.example.source.impl.PublicNovelSource
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in online check. Reads one public chapter, does not log in, download a book or save the text. */
@RunWith(AndroidJUnit4::class)
class NovelSourceLiveRepairDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private fun <T> value(result: SourceResult<T>): T = when (result) {
        is SourceResult.Success -> result.data
        is SourceResult.Error -> throw result.exception
    }

    private fun requireOnlineFlag() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveNovelRepair") == "true")
    }

    @Test fun suduguReachesSameTitleFromRegisteredLibrarySourceAndReadsFirstPublicChapter() = runBlocking {
        requireOnlineFlag()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = ViewModelStore()
        lateinit var vm: LibraryViewModel
        compose.runOnUiThread { vm = LibraryViewModel(app); store.put("novel-source-repair", vm) }
        compose.waitUntil(20_000) { vm.sourceManager.allSources.value.any { it.id == "sudugu" } }
        val source = vm.sourceManager.getSource("sudugu") as ComicSource
        val enabled = vm.sourceManager.enabledStates.value.toMap()
        val active = vm.currentSource.value?.id
        val aggregateKind = vm.aggregateKind.value
        val aggregateMode = vm.aggregateMode.value
        val multi = vm.prefs.multiLanguageSearch
        val query = "黑西游：冒名星君"
        try {
            vm.sourceManager.allSources.value.forEach { vm.sourceManager.setSourceEnabled(it.id, it.id == source.id) }
            val start = android.os.SystemClock.elapsedRealtime()
            compose.runOnUiThread {
                vm.setMultiLanguageSearch(false)
                vm.setAggregateMode(true)
                vm.setAggregateKind("novel")
                vm.aggregateSearch(query)
            }
            compose.waitUntil(35_000) { (vm.uiState.value as? LibraryUiState.AggregateResults)?.running == false }
            val elapsed = android.os.SystemClock.elapsedRealtime() - start
            compose.setContent { MyApplicationTheme { LibraryScreen(vm, onBookImported = {}) } }
            compose.onNodeWithText(query).assertIsDisplayed().performClick()
            compose.waitUntil(30_000) { compose.onAllNodesWithText("作品简介").fetchSemanticsNodes().isNotEmpty() }
            val book = value(source.getDetail("/2050/"))
            assertEquals(query, book.title)
            val chapters = value(source.getChapters(book.id))
            val first = chapters.first { it.title.contains("第1章") }
            assertFalse(first.external)
            assertTrue(value(source.getChapterText(first.id)).length > 300)
            println("LIVE_NOVEL_AUDIT sudugu exactId=${book.id} searchMs=$elapsed toc=${chapters.size} publicChapter=true")
        } finally {
            compose.runOnUiThread { compose.activity.setContent { } }
            enabled.forEach { (id, state) -> vm.sourceManager.setSourceEnabled(id, state) }
            active?.let { vm.sourceManager.setActiveSource(it) }
            compose.runOnUiThread {
                vm.setMultiLanguageSearch(multi)
                vm.setAggregateKind(aggregateKind)
                vm.setAggregateMode(aggregateMode)
                store.clear()
            }
        }
    }

    @Test fun fanqieFindsSameExactPublicWorkAndOpensMetadataAndDirectory() = runBlocking {
        requireOnlineFlag()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val source = PublicNovelSource(app, PublicNovelSite.FANQIE)
        val query = "西游：我的神通无上限"
        val start = android.os.SystemClock.elapsedRealtime()
        val results = value(source.search(query))
        val elapsed = android.os.SystemClock.elapsedRealtime() - start
        val book = results.first()
        assertEquals(query, book.title)
        assertEquals("7670797306144230462", book.id)
        assertEquals(query, value(source.getDetail(book.id)).title)
        val chapters = value(source.getChapters(book.id))
        assertTrue(chapters.isNotEmpty())
        println("LIVE_NOVEL_AUDIT fanqie exactId=${book.id} searchMs=$elapsed toc=${chapters.size} metadata=true")
    }
}
