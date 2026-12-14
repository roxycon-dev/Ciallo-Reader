package com.example.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.data.PreferencesManager
import com.example.source.*
import com.example.source.js.JsSourceRepo
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.*
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Full screen → real aggregate runner → live rail → staggered card. Only in-memory fixture books. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LibraryW6FlowTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun delayedHitsStayLinkedToTheirSourceAfterReorderingAndScrolling() {
        val app = compose.activity.application
        PreferencesManager(app).apply {
            hasSeenWelcome = true
            multiLanguageSearch = false
            multiLanguageOnlineLookup = false
        }
        // An unreachable index URL is not offline: the app would try the bundled mirrors.
        // Seed a valid empty index, keep the APK's own extras, and fail closed pre-bootstrap.
        val patch = JsSourceRepo::class.java.getDeclaredField("PATCH_VERSION")
            .apply { isAccessible = true }.getInt(null)
        val local = File(app.filesDir, "js_sources").apply { mkdirs() }
        File(local, "index.json").writeText("[]")
        app.getSharedPreferences("js_source_meta", 0).edit().putInt("patch_version", patch).apply()
        val allowAdultSources = PreferencesManager(app).showAdultSources
        assertFalse(JsSourceRepo.needsRepair(app, allowAdultSources))
        assertTrue(runBlocking { JsSourceRepo.loadCached(app, allowAdultSources) }.isNotEmpty())
        if (runCatching { WorkManager.getInstance(app) }.isFailure) {
            WorkManager.initialize(app, Configuration.Builder().build())
        }
        // Let WorkManager finish its own Room startup before opening the library database.
        // Otherwise teardown can race a background cursor when another fixture fails early.
        val startup = WorkManager.getInstance(app).getWorkInfosByTag("w6-empty-sandbox")
        compose.waitUntil(15_000) { startup.isDone }
        assertTrue(startup.get().isEmpty())
        val model = compose.runOnUiThread {
            ViewModelProvider(compose.activity, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[
                LibraryViewModel::class.java
            ]
        }
        compose.waitUntil(30_000) { model.sourcesReady.value }
        val first = LocalBooks("w6-a", "星河")
        val delayed = LocalBooks("w6-b", "云卷")
        val empty = LocalBooks("w6-c", "远帆")
        val fixtures = listOf(first, delayed, empty)
        runBlocking {
            with(model.sourceManager) {
                allSources.value.map { it.id }.forEach { unregisterSource(it) }
                fixtures.forEach { registerSource(it) }
                setActiveSource(first.id)
                assertEquals(fixtures.toSet(), availableSources.value.toSet())
            }
        }
        val opens = mutableListOf<SearchBook>()
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        LibraryScreen(model, onBookImported = {}, onOpenComic = { opens += it })
                    }
                }
            }
        }
        fun groups() = (model.uiState.value as? LibraryUiState.AggregateResults)?.groups.orEmpty()
        fun awaitResults(condition: () -> Boolean) {
            try {
                compose.waitUntil(10_000) {
                    // Search completion is posted to Android's looper, not Compose's frame clock.
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                        .idleFor(java.time.Duration.ofMillis(40))
                    condition()
                }
            } catch (error: ComposeTimeoutException) {
                throw AssertionError("Search groups: " + groups().map {
                    "${it.sourceId} loading=${it.loading} books=${it.books.size} error=${it.error}"
                }, error)
            }
        }
        try {
            compose.onNodeWithTag("library_query").performClick().performTextInput("晚风")
            compose.onNodeWithTag("library_submit").performTouchInput { click() }
            compose.waitUntil(10_000) { fixtures.all { it.calls.isNotEmpty() } }
            compose.onNodeWithTag("aggregate_live_rail").assertIsDisplayed()
            // B finishes first; A should be promoted ahead of the empty source when it returns.
            delayed.count.complete(8)
            empty.count.complete(0)
            awaitResults { groups().firstOrNull()?.sourceId == delayed.id && groups().first().books.size == 8 }
            compose.onNodeWithTag("aggregate_source_w6-b").assertIsSelected()
            first.count.complete(9)
            awaitResults { groups().size == 3 && groups().none { it.loading } }
            assertEquals(listOf("w6-b", "w6-a", "w6-c"), groups().map { it.sourceId })
            compose.onNodeWithTag("aggregate_source_w6-a").performTouchInput { click() }
            compose.waitUntil(8_000) {
                compose.onAllNodes(hasTestTag("aggregate_source_w6-a") and isSelected()).fetchSemanticsNodes().size == 1
            }
            compose.onNodeWithTag("aggregate_header_w6-a").assertIsDisplayed()
            val shots = File("build/w6-shots").apply { mkdirs() }
            captureScreenRoboImage(
                File(shots, "library-after-jump.png").absolutePath,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
            )
            compose.onNodeWithText("星河 · 晚风 1", useUnmergedTree = true).assertIsDisplayed()
                .performTouchInput { click() }
            compose.runOnIdle {
                assertEquals(listOf("w6-a" to "book-1"), opens.map { it.sourceId to it.id })
                fixtures.forEach { assertEquals(listOf("晚风"), it.calls.toList()) }
            }
        } finally {
            fixtures.forEach { it.count.complete(0) }
        }
    }

    private class LocalBooks(override val id: String, override val name: String) : ComicSource {
        override val capabilities = SourceCapabilities(supportComic = true, supportDownload = false)
        val calls = CopyOnWriteArrayList<String>()
        val count = CompletableDeferred<Int>()
        override suspend fun search(keyword: String): SourceResult<List<SearchBook>> {
            calls.add(keyword)
            return SourceResult.Success((1..count.await()).map {
                SearchBook("book-$it", id, "$name · $keyword $it", "原创图书")
            })
        }
        override suspend fun getDetail(bookId: String) = error("No lookup in this fixture")
        override suspend fun getDownloadInfo(bookId: String) = error("No downloads in this fixture")
        override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<ComicChapter>())
        override suspend fun getChapterImages(chapterId: String) = SourceResult.Success(emptyList<String>())
        override suspend fun login(credential: LoginCredential) = SourceResult.Success(false)
        override suspend fun logout() = Unit
        override suspend fun isLoggedIn() = false
    }
}
