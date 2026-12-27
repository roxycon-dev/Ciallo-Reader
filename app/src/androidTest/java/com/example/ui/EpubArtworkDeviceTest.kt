@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui

import android.net.Uri
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.BookRepository
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.reader.NovelInlineImages
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class EpubArtworkDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun localIllustrationChapterRenders() {
        val context = compose.activity.applicationContext
        val epub = File(context.cacheDir, "wenku-test.epub")
        org.junit.Assume.assumeTrue(epub.isFile)
        val tts = TtsManager(context)
        val prefs = PreferencesManager(context)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val (book, chapters) = runBlocking {
                val repo = BookRepository(context, db.bookDao(), db)
                val saved = repo.importBookFromUri(Uri.fromFile(epub), epub.name).getOrThrow()
                val all = db.bookDao().getChaptersListForBook(saved.id)
                val illustrated = all.first { NovelInlineImages.TOKEN_REGEX.findAll(it.content).count() >= 3 }
                val layout = prepareChapterLayout(illustrated, true, false)
                val paths = NovelInlineImages.TOKEN_REGEX.findAll(layout.formatted).map { it.groupValues[1] }.toList()
                assertTrue(paths.size >= 3)
                assertNotNull(NovelInlineImages.NovelImageCache.decodeSampledFromEpub(paths.first()))
                saved.copy(totalChapters = 1) to listOf(illustrated.copy(chapterOrder = 0))
            }
            compose.setContent {
                MyApplicationTheme {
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
        }
    }
}
