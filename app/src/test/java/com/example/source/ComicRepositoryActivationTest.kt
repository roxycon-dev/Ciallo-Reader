package com.example.source

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.source.impl.MangaDexSource
import com.example.source.js.JsComicSource
import com.example.source.js.JsSourceRepo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ComicRepositoryActivationTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private fun source(key: String, version: String = "1", imported: Boolean = false) =
        JsComicSource(context, key, key, version, "class Fixture extends ComicSource {}",
            loginRequired = key in JsSourceRepo.LOGIN_KEYS,
            importedClassName = if (imported) "Fixture" else null)

    @Test fun realBundledAndSyntheticIndexEntriesAreAllReachableIndependently() = runTest {
        val local = JsSourceRepo.loadCached(context, true)
        assertEquals(setOf("bilimanga", "vomic", "pufei", "aimanhua", "nineteen", "xipi"),
            local.map { it.sourceKey }.toSet())
        // A pinned registration fixture, not a claim about live search results.
        val dynamic = listOf("copy_manga", "copy_manga_multi_accounts", "picacg", "nhentai", "wnacg",
            "ehentai", "jm", "hitomi", "comick", "manwaba", "goda", "mxs",
            "manhuaren", "hcomic", "hot_manga", "mycomic").map { source(it) }
        val manager = SourceManager()
        manager.registerSource(MangaDexSource(context = context))
        assertEquals(22, manager.syncComicRepository(loadCached = { local }) { dynamic + local })
        val sites = manager.availableSources.value.filter { it.isComicSource }
        assertEquals(23, sites.map { it.id }.distinct().size)
        val incomplete = sites.filterNot {
            it is ComicSource && it.capabilities.supportSearch && it.capabilities.supportDownload
        }
        assertEquals(emptyList<String>(), incomplete.map { it.id })
        assertEquals(listOf("js_picacg"), sites.filter { it.capabilities.searchRequiresLogin }.map { it.id })
        assertEquals(setOf("js_picacg", "js_vomic"), sites.filter {
            it.capabilities.downloadRequiresLogin
        }.map { it.id }.toSet())
    }

    @Test fun stalledOrFailedUpdateNeverHidesTheLocalRegistry() = runTest {
        val saved = FakeSourceStorage().apply { saveActiveSourceId("js_favorite") }
        val manager = SourceManager(saved).apply { initialize() }
        manager.registerSource(MangaDexSource(context = context))
        val cached = source("favorite")
        val pending = CompletableDeferred<List<JsComicSource>>()
        val refresh = async {
            manager.syncComicRepository(loadCached = { listOf(cached) }) { pending.await() }
        }
        testScheduler.runCurrent()
        assertSame(cached, manager.activeSource.value)
        assertSame(cached, manager.getSource(cached.id))
        assertFalse(refresh.isCompleted)
        pending.complete(emptyList())
        assertEquals(0, refresh.await())
        assertSame(cached, manager.activeSource.value)
    }

    @Test fun authoritativeRefreshReplacesInstancesPrunesStaleAndKeepsImportsAndDisabledKeys() = runTest {
        val storage = FakeSourceStorage()
        val manager = SourceManager(storage).apply { initialize() }
        val imported = source("local", imported = true)
        val stale = source("removed")
        val disabled = source("disabled")
        val current = source("current")
        manager.registerSource(imported)
        manager.syncComicRepository { listOf(stale, disabled, current) }
        manager.setSourceEnabled(disabled.id, false)
        manager.setActiveSource(current.id)
        val replacement = source("current", "2")
        manager.syncComicRepository { listOf(replacement, source("local"), source("disabled", "2")) }
        assertSame(replacement, manager.activeSource.value)
        assertNull(manager.getSource(stale.id))
        assertSame(imported, manager.getSource(imported.id))
        assertFalse(manager.isSourceEnabled(disabled.id))
        assertFalse(manager.availableSources.value.any { it.id == disabled.id })
        manager.syncComicRepository { listOf(replacement) }
        manager.syncComicRepository { listOf(replacement, disabled) }
        assertFalse(manager.isSourceEnabled(disabled.id))
        assertEquals(false, storage.getSourceStates()[disabled.id])
    }

    @Test fun userSelectionWhileUpdatingWinsAndLateRefreshCannotRollbackNewerSnapshots() = runTest {
        val saved = FakeSourceStorage().apply { saveActiveSourceId("js_remote") }
        val manager = SourceManager(saved).apply { initialize() }
        val local = source("local")
        val first = CompletableDeferred<List<JsComicSource>>()
        val initial = async {
            manager.syncComicRepository(loadCached = { listOf(local) }) { first.await() }
        }
        testScheduler.runCurrent()
        manager.setActiveSource(local.id)
        val current = source("remote", "2")
        val manual = async { manager.syncComicRepository { listOf(current, local) } }
        testScheduler.runCurrent()
        assertFalse(manual.isCompleted)
        first.complete(listOf(source("remote"), local))
        initial.await()
        manual.await()
        assertSame(current, manager.getSource(current.id))
        assertSame(local, manager.activeSource.value)
    }
}
