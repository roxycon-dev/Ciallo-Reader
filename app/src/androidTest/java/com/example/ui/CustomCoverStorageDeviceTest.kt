package com.example.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.CoverAccess
import com.example.data.CustomCoverRepository
import com.example.data.favorite.FavoriteEntity
import com.example.i18n.tr
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CustomCoverStorageDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun cacheButtonLeavesArtworkIntactAndOnlyConfirmedRemovalResetsBothTables() {
        val base = compose.activity
        val root = File(base.cacheDir, "storage-test-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getDataDir() = root
            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
            override fun getExternalCacheDirs() = emptyArray<File>()
            override fun getExternalFilesDirs(type: String?) = emptyArray<File>()
            override fun getExternalMediaDirs() = emptyArray<File>()
        }
        val db = Room.inMemoryDatabaseBuilder(base, AppDatabase::class.java).build()
        val repository = CustomCoverRepository(context, db) { CoverAccess(false, emptySet(), false) }
        try {
            val cache = File(context.cacheDir, "image_cache/test").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(4096)) }
            val cover = File(context.filesDir, "custom_covers/book_1_abcd1234.jpg").apply {
                parentFile!!.mkdirs(); writeBytes(ByteArray(2048))
            }
            val original = File(context.filesDir, "epub_covers/test.jpg").apply {
                parentFile!!.mkdirs(); writeBytes(ByteArray(128))
            }
            runBlocking {
                db.bookDao().insertBook(Book(title = "月光", filePath = "", coverUri = original.path, customCoverUri = cover.path))
                db.favoriteDao().insertFavorite(FavoriteEntity("test", "id", "月光", customCoverPath = cover.path))
            }
            compose.setContent {
                MyApplicationTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalContext provides context, LocalReduceMotion provides true) {
                        CacheManagementScreen(onBack = {}, onClearCustomCovers = repository::clearAll)
                    }
                }
            }
            val grid = compose.onNodeWithTag("storage-grid")
            val clear = hasTestTag("storage-clear-cache")
            compose.waitUntil(20_000) { compose.onAllNodes(clear and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(clear).performScrollTo().performClick()
            compose.waitUntil(20_000) { !cache.exists() }
            assertTrue(cover.exists())
            runBlocking {
                assertEquals(cover.path, db.bookDao().getAllBooksSync().single().effectiveCoverUri)
                assertTrue(db.favoriteDao().hasCustomCovers())
            }
            val label = tr("自定义书封") + " · " + tr("%d 张").format(1)
            compose.waitUntil(20_000) {
                compose.onAllNodes(hasText(tr("清理可再生缓存"))).fetchSemanticsNodes().isNotEmpty()
            }
            grid.performScrollToNode(hasText(label))
            compose.onNodeWithText(label).performClick()
            compose.onNodeWithText(tr("取消")).performClick()
            compose.waitForIdle()
            assertTrue(cover.exists())
            compose.onNodeWithText(label).performClick()
            compose.onNodeWithText(tr("删除")).performClick()
            compose.waitUntil(20_000) { !cover.exists() }
            assertTrue(original.isFile)
            runBlocking {
                assertEquals(original.path, db.bookDao().getAllBooksSync().single().effectiveCoverUri)
                assertFalse(db.favoriteDao().hasCustomCovers())
            }
            compose.waitForIdle()
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
