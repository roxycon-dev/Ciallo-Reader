package com.example.library

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.SearchBook
import com.example.source.SourceManager
import com.example.source.js.JsComicSource
import com.example.source.storage.SourceStorage
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogDecoder
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Identity and local resolution only. No source scripts are evaluated and no worker is enqueued. */
@RunWith(AndroidJUnit4::class)
class LegacyComicWorkerPolicyDeviceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun everyOtherLegacyIdChecksPauseAndPersistentOffBeforeItsCache() = runBlocking {
        val paused = catalog(OTHER_LEGACY)
        val resumed = catalog(emptySet())
        assertEquals(OTHER_LEGACY + "js_comick", ManagedSourceCatalogDecoder.legacyComicSourceIds)
        assertEquals(38, paused.sources.size)
        assertTrue(resumed.preservesIdsFrom(paused))

        OTHER_LEGACY.forEach { id ->
            val old = local(id)
            val settingsOn = ReadOnlyPreferences(emptyMap())
            val settingsOff = ReadOnlyPreferences(mapOf(id to false))
            val on = SourceManager(settingsOn).apply { initialize() }
            val off = SourceManager(settingsOff).apply { initialize() }
            var reads = 0
            val load: suspend () -> ComicSource? = { reads++; old }

            val pausedDecision = ComicDownloadSourceResolution.PolicyHeld(ComicDownloadSourceResolution.HoldReason.OFFICIAL_PAUSED)
            assertEquals("$id refused with paused official cache", pausedDecision,
                resolveLegacyComicWorkerSource(id, on, paused, old, load))
            assertEquals("$id refused in a cold worker without a cache", pausedDecision,
                resolveLegacyComicWorkerSource(id, on, paused, null, load))
            assertEquals("$id must not open the legacy path while paused", 0, reads)
            assertTrue(on.isSourceEnabled(id))

            val fromCache = resolveLegacyComicWorkerSource(id, on, resumed, old, load).resolved()
            assertSame(old, fromCache)
            assertEquals(id, fromCache?.id)
            assertEquals(0, reads)
            assertSame(old, resolveLegacyComicWorkerSource(id, on, resumed, null, load).resolved())
            assertEquals(1, reads)

            assertEquals("$id explicit off survives unpause",
                ComicDownloadSourceResolution.PolicyHeld(ComicDownloadSourceResolution.HoldReason.USER_DISABLED),
                resolveLegacyComicWorkerSource(id, off, resumed, old, load))
            assertFalse(off.isSourceEnabled(id))
            assertEquals(1, reads)
        }
    }

    @Test fun authenticLocalOwnerWinsButExplicitUserOffWinsOverThatOwner() = runBlocking {
        val id = "js_goda"
        val installed = catalog(setOf(id))
        val stale = local(id)
        val user = local(id, imported = true)
        val prefs = SourceManager()
        prefs.registerCustomSource(user)

        assertSame(user, resolveLegacyComicWorkerSource(id, prefs, installed, stale) {
            throw AssertionError("A local custom definition already owns the ID")
        }.resolved())
        assertSame(user, resolveLegacyComicWorkerSource(id, SourceManager(), installed, user) {
            throw AssertionError("An explicit cached local import is allowed")
        }.resolved())

        prefs.setSourceEnabled(id, false)
        assertEquals(ComicDownloadSourceResolution.PolicyHeld(ComicDownloadSourceResolution.HoldReason.USER_DISABLED),
            resolveLegacyComicWorkerSource(id, prefs, installed, user) {
                throw AssertionError("A disabled user source must not resolve")
            })
        assertSame(user, prefs.getSource(id))
    }

    @Test fun invalidCacheAndFallbackCannotReturnAnotherSourceIdOrWidenScope() = runBlocking {
        val id = "js_manhuaren"
        val old = local(id)
        val different = local("js_mycomic", imported = true)
        val prefs = SourceManager()
        val active = catalog(emptySet())
        assertEquals(ComicDownloadSourceResolution.Missing,
            resolveLegacyComicWorkerSource(id, prefs, active, different) { different })
        assertSame(old, resolveLegacyComicWorkerSource(id, prefs, active, different) { old }.resolved())

        listOf("repo_fixture_comic", "js_import_0123456789abcdef0123456789abcdef", "mangadex", "js_bilimanga")
            .forEach { outOfScope ->
                assertEquals(ComicDownloadSourceResolution.Missing,
                    resolveLegacyComicWorkerSource(outOfScope, prefs, active, old) {
                        throw AssertionError("This policy must not take over any other source")
                    })
            }
        val unprovenOverride = object : ComicSource by old {}
        assertEquals(ComicDownloadSourceResolution.PolicyHeld(ComicDownloadSourceResolution.HoldReason.OFFICIAL_PAUSED),
            resolveLegacyComicWorkerSource(id, prefs, catalog(setOf(id)), unprovenOverride) {
                throw AssertionError("A cache of unknown ownership cannot reopen a paused source")
            })
    }

    @Test fun workerHoldChangesOnlyCurrentTaskStatusAndLeavesItsProgressAndIds() {
        val book = SearchBook("fixture-book", "js_goda", "Owned Work", author = "The fixture author", cover = null)
        val chapter = ComicChapter("fixture-chapter", "A public chapter", order = 4f)
        val active = ComicDownloadTask(chapter.id, book, chapter, ComicDownloadStatus.DOWNLOADING,
            progress = 0.45f, error = "existing note", catalogIndex = 4)
        val paused = requireNotNull(active.pausedBySourcePolicy())
        assertEquals(active.copy(status = ComicDownloadStatus.PAUSED), paused)
        assertEquals(ComicDownloadManager.taskId(active.book, active.chapterId),
            ComicDownloadManager.taskId(paused.book, paused.chapterId))
        (ComicDownloadStatus.entries - ComicDownloadStatus.DOWNLOADING).forEach {
            assertNull(active.copy(status = it).pausedBySourcePolicy())
        }
    }

    private fun ComicDownloadSourceResolution.resolved(): ComicSource =
        (this as? ComicDownloadSourceResolution.Available)?.source
            ?: throw AssertionError("Expected a permitted source, got $this")

    private fun local(id: String, imported: Boolean = false): JsComicSource =
        JsComicSource(app, id.removePrefix("js_"), "Owned identity fixture", "0", script = "",
            importedClassName = "Fixture".takeIf { imported })

    private fun catalog(paused: Set<String>): ManagedSourceCatalog {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val base = assets.open("catalog-304-public.json").bufferedReader().use { it.readText() }
        val list = JSONObject(base).getJSONArray("sources")
        for (index in 0 until list.length()) {
            val entry = list.getJSONObject(index)
            if (entry.getString("id") in paused) entry.put("availability", "paused")
        }
        return ManagedSourceCatalogDecoder.decodeV2(list.toString())
    }

    private class ReadOnlyPreferences(private val states: Map<String, Boolean>) : SourceStorage {
        override suspend fun getSourceStates() = states
        override suspend fun getActiveSourceId(): String? = null
        override suspend fun getCustomSourceJsons() = emptyMap<String, String>()
        override suspend fun saveSourceState(sourceId: String, enabled: Boolean): Unit =
            error("Worker source lookup must not modify the enabled setting")
        override suspend fun saveActiveSourceId(sourceId: String): Unit =
            error("Worker source lookup must not change the selected source")
        override suspend fun saveCustomSourceJson(sourceId: String, jsonContent: String): Unit =
            error("Worker source lookup must not modify local imports")
        override suspend fun removeCustomSourceJson(sourceId: String): Unit =
            error("Worker source lookup must not delete local imports")
    }

    private companion object {
        val OTHER_LEGACY = setOf(
            "js_copy_manga", "js_copy_manga_multi_accounts", "js_hot_manga", "js_picacg", "js_nhentai",
            "js_ehentai", "js_wnacg", "js_jm", "js_hitomi", "js_manwaba", "js_goda", "js_mxs",
            "js_manhuaren", "js_hcomic", "js_mycomic",
        )
    }
}
