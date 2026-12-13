package com.example.discover

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.source.ComicInfo
import com.example.source.SearchBook
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiscoverAtomicPageTest {
    private val app get() = ApplicationProvider.getApplicationContext<Context>()
    private val comic get() = DiscoverStore(app)
    private val novel get() = DiscoverStore(app, DiscoverPartition.NOVEL)
    private fun row(id: String, state: String = "ongoing") =
        DiscoverEntry(SearchBook(id, "local", id, "author", comicInfo = ComicInfo(status = state)))
    private fun navigation(id: String) = JSONObject().put("cursor", id).put("entryCount", 1)

    @Before @After fun reset() {
        for (store in listOf(comic, novel)) {
            store.clearCache()
            store.prefs.edit().clear().commit()
        }
    }

    @Test fun clearingOnePartitionRejectsItsLateWriterButNotAnother() = runBlocking {
        val comicGeneration = comic.generation
        val novelGeneration = novel.generation
        comic.clearCache()
        val newer = comic.generation
        comic.persistPage("feed", listOf(row("new")), navigation("new"), newer)
        comic.persistPage("feed", listOf(row("late")), navigation("late"), comicGeneration)
        novel.persistPage("feed", listOf(row("novel")), navigation("novel"), novelGeneration)
        val snapshot = requireNotNull(comic.readPage("feed"))
        assertEquals("new", snapshot.entries.single().book.id)
        assertEquals("new", snapshot.navigation?.getString("cursor"))
        assertEquals("novel", novel.readCache("feed").single().book.id)
    }

    @Test fun diskEvictionAndLegacyPreferenceMigrationPreserveRowsAndCursor() {
        val store = comic
        val legacy = app.getSharedPreferences("discover_cache", Context.MODE_PRIVATE)
        store.writeCache("feed", listOf(row("original")), navigation("first"))
        val file = File(app.cacheDir, "discover").listFiles()!!.single { it.extension == "json" }
        legacy.edit().putString("feed", file.readText()).commit()
        assertTrue(file.delete())
        assertEquals("original", store.readCache("feed").single().book.id)
        assertTrue(legacy.contains("feed"))
        store.writeCache("feed", listOf(row("migrated")))
        assertFalse(legacy.contains("feed"))
        assertEquals("first", store.readPage("feed")?.navigation?.getString("cursor"))
        assertEquals("migrated", store.readCache("feed").single().book.id)
        assertTrue(file.delete())
        assertTrue(store.readCache("feed").isEmpty())
        store.writeCache("feed", listOf(row("restored")), navigation("fresh"))
        assertEquals("restored", store.readCache("feed").single().book.id)
    }

    @Test fun choosingEnglishDoesNotAlterSourceStatusOrFilterSelection() {
        val old = AppLocale.language
        try {
            AppLocale.language = AppLanguage.EN
            val work = DiscoverWork("two", listOf(row("old", "已完结"), row("new", "Ongoing")), 1.0)
            assertEquals("Ongoing", SerialStatus.ONGOING.label)
            assertEquals("Completed", SerialStatus.COMPLETED.label)
            assertEquals("Hiatus", SerialStatus.HIATUS.label)
            for (status in listOf(SerialStatus.ONGOING, SerialStatus.COMPLETED, SerialStatus.HIATUS)) {
                assertEquals(status, serialStatus(status.label))
            }
            assertEquals("new", filterWorkStatus(listOf(work), SerialStatus.ONGOING).single().book.id)
            assertEquals("old", filterWorkStatus(listOf(work), SerialStatus.COMPLETED).single().book.id)
            assertTrue(filterWorkStatus(listOf(work), SerialStatus.HIATUS).isEmpty())
            assertEquals("完结", SerialStatus.COMPLETED.key)
        } finally {
            AppLocale.language = old
        }
    }
}
