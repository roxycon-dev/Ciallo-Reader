package com.example.source

import com.example.source.impl.JsonBookSource
import com.example.source.storage.SourceStorage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class OfficialSourceRegistryTest {
    private fun fixtureSource(id: String, label: String = id, custom: Boolean = false): BookSource =
        JsonBookSource(SourceConfig(
            id = id, name = label, baseUrl = "https://example.com",
            search = SearchRule(url = "https://example.com/search?q={keyword}", listPath = "items"),
            isCustom = custom
        ))

    @Test fun installsNewProviderAndChoosesLatestInstanceWithoutWritingUserState() = runTest {
        val state = MemoryStorage()
        val app = SourceManager(state)
        val first = fixtureSource("repo_public", "First")
        val next = fixtureSource("repo_public", "Changed")
        app.registerSource(fixtureSource("native"))
        val writesBefore = state.writes
        app.installOfficialCatalogSources(listOf(first))
        assertSame(first, app.getSource("repo_public"))
        assertTrue(app.availableSources.value.contains(first))
        assertEquals(writesBefore, state.writes)
        app.setActiveSource("repo_public")
        val writesAfterSelection = state.writes
        app.installOfficialCatalogSources(listOf(next))
        assertSame(next, app.activeSource.value)
        assertEquals(writesAfterSelection, state.writes)
    }

    @Test fun repositoryCannotShadowLocalSourceAndCannotExposeDuplicateId() = runTest {
        val app = SourceManager()
        val local = fixtureSource("repo_conflict", "User", custom = true)
        val incoming = fixtureSource("repo_conflict", "Remote")
        app.registerCustomSource(local)
        app.installOfficialCatalogSources(listOf(incoming))
        assertSame(local, app.getSource("repo_conflict"))
        assertTrue(app.isCustomSource("repo_conflict"))
        assertEquals(1, app.allSources.value.count { it.id == "repo_conflict" })
        assertFalse(app.allSources.value.contains(incoming))
    }

    @Test fun invalidNamespaceOrDuplicateLeavesOldSnapshotUntouched() = runTest {
        val app = SourceManager()
        val old = fixtureSource("repo_old")
        app.installOfficialCatalogSources(listOf(old))
        val bad = listOf(
            listOf(fixtureSource("repo_new"), fixtureSource("zlibrary")),
            listOf(fixtureSource("repo_dupe"), fixtureSource("repo_dupe"))
        )
        for (next in bad) {
            try { app.installOfficialCatalogSources(next); fail("invalid manifest applied") }
            catch (_: IllegalArgumentException) { }
            assertEquals(listOf(old), app.allSources.value)
        }
    }

    @Test fun repositoryRemovalAndReloadRetainUserOptOut() = runTest {
        val state = MemoryStorage()
        val firstManager = SourceManager(state)
        val source = fixtureSource("repo_saved")
        firstManager.installOfficialCatalogSources(listOf(source))
        firstManager.setSourceEnabled(source.id, false)
        val writesBefore = state.writes
        firstManager.installOfficialCatalogSources(emptyList())
        assertNull(firstManager.getSource(source.id))
        assertEquals(writesBefore, state.writes)
        val nextManager = SourceManager(state)
        nextManager.initialize()
        nextManager.installOfficialCatalogSources(listOf(source))
        assertSame(source, nextManager.getSource(source.id))
        assertFalse(nextManager.isSourceEnabled(source.id))
        assertTrue(nextManager.availableSources.value.isEmpty())
    }

    @Test fun pendingRepositorySelectionRestoresUnlessUserHasChosenAnotherSource() = runTest {
        val state = MemoryStorage().apply { selected = "repo_active" }
        val manager = SourceManager(state)
        val native = fixtureSource("native")
        val managed = fixtureSource("repo_active")
        manager.initialize()
        manager.registerSource(native)
        manager.installOfficialCatalogSources(listOf(managed))
        assertSame(managed, manager.activeSource.value)
        manager.installOfficialCatalogSources(emptyList())
        assertSame(native, manager.activeSource.value)
        manager.installOfficialCatalogSources(listOf(managed))
        assertSame(managed, manager.activeSource.value)
        manager.installOfficialCatalogSources(emptyList())
        manager.setActiveSource("native")
        manager.installOfficialCatalogSources(listOf(managed))
        assertSame(native, manager.activeSource.value)
    }

    @Test fun localRemoveCannotEraseARepositoryProviderOrItsPreference() = runTest {
        val state = MemoryStorage()
        val manager = SourceManager(state)
        val source = fixtureSource("repo_managed")
        manager.installOfficialCatalogSources(listOf(source))
        manager.setSourceEnabled(source.id, false)
        val before = state.writes
        manager.unregisterSource(source.id)
        assertSame(source, manager.getSource(source.id))
        assertFalse(manager.isSourceEnabled(source.id))
        assertEquals(before, state.writes)
    }

    @Test fun officialMaintenanceDoesNotChangeUserPreferencesOrOtherSourceAvailability() = runTest {
        val state = MemoryStorage()
        val manager = SourceManager(state)
        val first = fixtureSource("repo_maintenance")
        val other = fixtureSource("repo_stays_enabled")
        manager.installOfficialCatalogSources(listOf(first, other))
        manager.setActiveSource(first.id)
        val before = state.writes

        manager.installOfficialCatalogSources(listOf(first, other), pausedSourceIds = setOf(first.id))
        assertSame(first, manager.getSource(first.id))
        assertEquals(setOf(first.id), manager.pausedOfficialSourceIds.value)
        assertEquals(listOf(other), manager.availableSources.value)
        assertSame(other, manager.activeSource.value)
        assertTrue(manager.isSourceEnabled(first.id))
        assertEquals(first.id, state.selected)
        assertEquals(before, state.writes)

        manager.installOfficialCatalogSources(listOf(first, other))
        assertEquals(setOf(first.id, other.id), manager.availableSources.value.map { it.id }.toSet())
        assertTrue(manager.pausedOfficialSourceIds.value.isEmpty())
        assertSame(first, manager.activeSource.value)
        assertEquals(before, state.writes)
    }

    @Test fun officialMaintenanceCannotSuspendLocalProviderWithTheSameIdentifier() = runTest {
        val manager = SourceManager()
        val collision = "repo_collision"
        val custom = fixtureSource(collision, label = "Local", custom = true)
        manager.registerCustomSource(custom)
        manager.installOfficialCatalogSources(listOf(fixtureSource(collision)), pausedSourceIds = setOf(collision))
        assertSame(custom, manager.availableSources.value.single())
        assertTrue(manager.pausedOfficialSourceIds.value.isEmpty())
    }

    private class MemoryStorage : SourceStorage {
        val enabled = mutableMapOf<String, Boolean>()
        var selected: String? = null
        var writes: Int = 0
        override suspend fun saveSourceState(sourceId: String, enabled: Boolean) {
            this.enabled[sourceId] = enabled; writes++
        }
        override suspend fun getSourceStates() = enabled.toMap()
        override suspend fun saveActiveSourceId(sourceId: String) { selected = sourceId; writes++ }
        override suspend fun getActiveSourceId() = selected
        override suspend fun saveCustomSourceJson(sourceId: String, jsonContent: String) { writes++ }
        override suspend fun getCustomSourceJsons() = emptyMap<String, String>()
        override suspend fun removeCustomSourceJson(sourceId: String) { writes++ }
    }
}
