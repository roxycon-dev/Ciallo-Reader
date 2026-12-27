@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui

import com.example.data.epubFixtureUri
import com.example.data.buildEpubWithImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.BookRepository
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.reader.NovelInlineImages
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = android.app.Application::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class EpubArtworkUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun localIllustrationChapterRenders() {
        val context = compose.activity.applicationContext
        val epub = File(context.cacheDir, "wenku-test.epub")
        val real = System.getenv("CIALLO_TEST_EPUB_FILE")?.takeIf { it.isNotBlank() }
        if (real == null) buildEpubWithImage(epub, imageCount = 3)
        else File(real).copyTo(epub, overwrite = true)
        val tts = TtsManager(context)
        val prefs = PreferencesManager(context)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val (book, chapters) = runBlocking {
                val repo = BookRepository(context, db.bookDao(), db)
                val saved = repo.importBookFromUri(epubFixtureUri(epub), epub.name).getOrThrow()
                val all = db.bookDao().getChaptersListForBook(saved.id)
                val illustrated = all.first { NovelInlineImages.TOKEN_REGEX.findAll(it.content).count() >= 3 }
                val layout = prepareChapterLayout(illustrated, true, false)
                val paths = NovelInlineImages.TOKEN_REGEX.findAll(layout.formatted).map { it.groupValues[1] }.toList()
                assertTrue(paths.size >= 3)
                assertNotNull(NovelInlineImages.NovelImageCache.decodeSampledFromEpub(paths.first()))
                saved.copy(totalChapters = 1) to listOf(illustrated.copy(chapterOrder = 0))
            }
            compose.setContent {
                MaterialTheme {
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = chapters,
                        readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                        onUpdateProgress = { _, _, _, _ -> }, prefs = prefs, ttsManager = tts,
                        highlights = emptyList(), bookmarks = emptyList(), onAddBookmark = { _, _, _, _, _ -> },
                        onDeleteBookmark = {}, onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {}
                    )
                }
            }
            compose.waitUntil(45_000) {
                compose.onAllNodes(hasContentDescription("插图") or hasContentDescription("Illustration"), true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            compose.runOnIdle { tts.release() }
            db.close()
            epub.delete()
        }
    }
}
