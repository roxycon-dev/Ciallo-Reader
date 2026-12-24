package com.example.source.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SourceCatalogSyncBehaviorTest {
    private class Prefs(var auto: Boolean = true, var checked: Long? = null) : SourceCatalogSyncPreferences {
        val settingsWrites = mutableListOf<Boolean>()
        var failTimeSave = false
        override fun loadAutoSync() = auto
        override fun saveAutoSync(enabled: Boolean) { settingsWrites += enabled; auto = enabled }
        override fun lastCheckedAt() = checked
        override fun saveLastCheckedAt(value: Long) {
            if (failTimeSave) error("synthetic prefs storage failure")
            checked = value
        }
    }

    private class Backend(
        var cache: SourceCatalogStatus? = SourceCatalogStatus(1, 4),
        var next: SourceCatalogRefresh = SourceCatalogRefresh(SourceCatalogStatus(2, 5), true)
    ) : SourceCatalogSyncBackend {
        var failure: Exception? = null
        var restoreFailure: Exception? = null
        var beforeCommit: CompletableDeferred<Unit>? = null
        var afterCancelDecision: CompletableDeferred<Unit>? = null
        var requests = 0
        var installs = 0
        var restores = 0
        override suspend fun restore(): SourceCatalogStatus? {
            restores++
            restoreFailure?.let { throw it }
            return cache
        }
        override suspend fun refresh(stillRequested: () -> Boolean): SourceCatalogRefresh? {
            requests++
            beforeCommit?.await()
            if (!stillRequested()) {
                afterCancelDecision?.await()
                return null
            }
            failure?.let { throw it }
            cache = next.installed
            installs += if (next.changed) 1 else 0
            return next
        }
    }

    private fun TestScope.build(backend: Backend, prefs: Prefs = Prefs()) =
        SourceCatalogSyncController(
            scope = backgroundScope,
            backend = backend,
            preferences = prefs,
            elapsedMillis = { testScheduler.currentTime },
            wallMillis = { 1_700_000_000_000L + testScheduler.currentTime },
            launchDelayMillis = 800, autoWindowMillis = 15_000, failedAutoWindowMillis = 1_000
        )

    @Test fun displayVersionTracksInstalledRevisionAndSurvivesFailedRefresh() = runTest {
        val ops = Backend(
            cache = SourceCatalogStatus(21, 4, displayVersion = "2026.12.24.01"),
            next = SourceCatalogRefresh(SourceCatalogStatus(22, 5, displayVersion = "2026.12.24.02"), true),
        )
        val ctrl = build(ops)
        ctrl.restoreCached()
        assertEquals("2026.12.24.01", ctrl.state.value.displayVersion)
        ctrl.syncNow()
        runCurrent()
        assertEquals(22, ctrl.state.value.revision)
        assertEquals("2026.12.24.02", ctrl.state.value.displayVersion)
        ops.failure = SourceCatalogSyncException(SourceCatalogSyncFailure.Offline)
        ctrl.syncNow()
        runCurrent()
        assertEquals(SourceCatalogSyncPhase.Failed, ctrl.state.value.phase)
        assertEquals(22, ctrl.state.value.revision)
        assertEquals("2026.12.24.02", ctrl.state.value.displayVersion)
    }

    @Test fun defaultStartupRestoresCacheBeforeDelayedNetworkAndCoalescesWithinWindow() = runTest {
        val ops = Backend(beforeFirstResult()) // local snapshot must not depend on network
        ops.beforeCommit = CompletableDeferred()
        val ctrl = build(ops)
        assertTrue(ctrl.autoSync.value)
        ctrl.onAppOpened()
        ctrl.onAppOpened()
        ctrl.restoreCached()
        runCurrent()
        assertEquals(SourceCatalogSyncPhase.Idle, ctrl.state.value.phase)
        assertEquals(1, ctrl.state.value.revision)
        assertEquals(1, ops.restores)
        assertEquals(0, ops.requests)
        advanceTimeBy(799)
        runCurrent()
        assertEquals(0, ops.requests)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, ops.requests)
        assertEquals(SourceCatalogSyncPhase.Checking, ctrl.state.value.phase)
        assertEquals(1, ctrl.state.value.revision)
        ops.beforeCommit?.complete(Unit)
        runCurrent()
        assertEquals(SourceCatalogSyncPhase.Updated, ctrl.state.value.phase)
        assertEquals(2, ctrl.state.value.revision)
        ctrl.onAppOpened()
        advanceTimeBy(800)
        runCurrent()
        assertEquals(1, ops.requests)
    }

    @Test fun disabledSettingPersistsAcrossControllerRecreationAndManualRemainsEnabled() = runTest {
        val prefs = Prefs()
        val ops = Backend()
        val before = build(ops, prefs)
        before.onAppOpened()
        runCurrent()
        before.setAutoSync(false)
        runCurrent()
        advanceTimeBy(800)
        runCurrent()
        assertEquals(0, ops.requests)
        assertEquals(listOf(false), prefs.settingsWrites)

        val after = build(ops, prefs)
        assertFalse(after.autoSync.value)
        after.onAppOpened()
        advanceTimeBy(800)
        runCurrent()
        assertEquals(0, ops.requests)
        after.syncNow()
        after.syncNow()
        runCurrent()
        assertEquals(1, ops.requests)
        assertEquals(SourceCatalogSyncPhase.Updated, after.state.value.phase)
        assertFalse(after.autoSync.value)
    }

    @Test fun manualTapPromotesAndJoinsInFlightAutomaticEvenWhenAutoIsTurnedOff() = runTest {
        val prefs = Prefs()
        val ops = Backend()
        ops.beforeCommit = CompletableDeferred()
        val ctrl = build(ops, prefs)
        ctrl.onAppOpened()
        advanceTimeBy(800)
        runCurrent()
        ctrl.syncNow()
        ctrl.syncNow()
        ctrl.setAutoSync(false)
        runCurrent()
        ops.beforeCommit?.complete(Unit)
        runCurrent()
        assertEquals(1, ops.requests)
        assertEquals(1, ops.installs)
        assertEquals(SourceCatalogSyncPhase.Updated, ctrl.state.value.phase)
        assertFalse(ctrl.autoSync.value)
    }

    @Test fun disablingAnAutomaticCheckBeforeCommitLeavesOldRevisionAndPreviousTimestamp() = runTest {
        val prefs = Prefs(checked = 90L)
        val ops = Backend()
        ops.beforeCommit = CompletableDeferred()
        val ctrl = build(ops, prefs)
        ctrl.onAppOpened()
        advanceTimeBy(800)
        runCurrent()
        assertEquals(SourceCatalogSyncPhase.Checking, ctrl.state.value.phase)
        ctrl.setAutoSync(false)
        runCurrent()
        ops.beforeCommit?.complete(Unit)
        runCurrent()
        assertEquals(0, ops.installs)
        assertEquals(1, ctrl.state.value.revision)
        assertEquals(90L, ctrl.state.value.lastCheckedAtMillis)
        assertEquals(SourceCatalogSyncPhase.Idle, ctrl.state.value.phase)
        assertEquals(1, ops.cache?.revision)
    }

    @Test fun lateManualTapRetriesWhenAnAutomaticRequestAlreadyDecidedToStop() = runTest {
        val ops = Backend()
        ops.beforeCommit = CompletableDeferred()
        ops.afterCancelDecision = CompletableDeferred()
        val ctrl = build(ops)
        ctrl.onAppOpened()
        advanceTimeBy(800)
        runCurrent()
        ctrl.setAutoSync(false)
        runCurrent()
        ops.beforeCommit?.complete(Unit)
        runCurrent() // First backend call now decided it must not commit.
        ctrl.syncNow()
        runCurrent()
        ops.afterCancelDecision?.complete(Unit)
        runCurrent()
        assertEquals(2, ops.requests)
        assertEquals(1, ops.installs)
        assertEquals(SourceCatalogSyncPhase.Updated, ctrl.state.value.phase)
    }

    @Test fun networkFailureRetainsOldMetadataAndManualRetriesToLatestWithoutReinstall() = runTest {
        val ops = Backend(freshInstalled())
        val prefs = Prefs(checked = 90L)
        ops.failure = SourceCatalogSyncException(SourceCatalogSyncFailure.Offline)
        val ctrl = build(ops, prefs)
        ctrl.syncNow()
        runCurrent()
        assertEquals(SourceCatalogSyncPhase.Failed, ctrl.state.value.phase)
        assertEquals(SourceCatalogSyncFailure.Offline, ctrl.state.value.failure)
        assertEquals(1, ctrl.state.value.revision)
        assertEquals(4, ctrl.state.value.managedSourceCount)
        assertEquals(0, ops.installs)
        assertEquals(1_700_000_000_000L, prefs.checked)

        ops.failure = null
        ops.next = SourceCatalogRefresh(SourceCatalogStatus(1, 4), false)
        ctrl.syncNow()
        runCurrent()
        assertEquals(SourceCatalogSyncPhase.UpToDate, ctrl.state.value.phase)
        assertNull(ctrl.state.value.failure)
        assertEquals(1, ctrl.state.value.revision)
        assertEquals(2, ops.requests)
        assertEquals(0, ops.installs)
    }

    @Test fun cancellationDoesNotPublishFailureAndAnExplicitRetryCanRecover() = runTest {
        val ops = Backend()
        val ctrl = build(ops)
        ops.failure = CancellationException("synthetic user cancellation")
        ctrl.syncNow()
        runCurrent()
        assertEquals(SourceCatalogSyncPhase.Idle, ctrl.state.value.phase)
        assertEquals(1, ctrl.state.value.revision)
        assertNull(ctrl.state.value.failure)
        ops.failure = null
        ctrl.syncNow()
        runCurrent()
        assertEquals(SourceCatalogSyncPhase.Updated, ctrl.state.value.phase)
    }

    @Test fun enablingAfterOptOutInitiatesAutomaticCheckAndHonorsNewPreference() = runTest {
        val prefs = Prefs(auto = false)
        val ops = Backend()
        val ctrl = build(ops, prefs)
        ctrl.setAutoSync(true)
        runCurrent()
        assertEquals(listOf(true), prefs.settingsWrites)
        assertTrue(ctrl.autoSync.value)
        assertEquals(1, ops.requests)
        assertEquals(SourceCatalogSyncPhase.Updated, ctrl.state.value.phase)
    }


    @Test fun failedLocalRestoreDoesNotPreventFetchingUsableCatalog() = runTest {
        val ops = Backend()
        ops.restoreFailure = java.io.IOException("synthetic unreadable cache")
        val ctrl = build(ops)
        ctrl.syncNow()
        runCurrent()
        assertEquals(1, ops.requests)
        assertEquals(1, ops.installs)
        assertEquals(SourceCatalogSyncPhase.Updated, ctrl.state.value.phase)
        assertEquals(2, ctrl.state.value.revision)
    }

    @Test fun failureToPersistCheckTimeDoesNotHideAnAlreadyCommittedUpdate() = runTest {
        val ops = Backend()
        val prefs = Prefs().apply { failTimeSave = true }
        val ctrl = build(ops, prefs)
        ctrl.syncNow()
        runCurrent()
        assertEquals(1, ops.installs)
        assertEquals(SourceCatalogSyncPhase.Updated, ctrl.state.value.phase)
        assertEquals(2, ctrl.state.value.revision)
    }
    private fun beforeFirstResult() = SourceCatalogStatus(1, 4)
    private fun freshInstalled() = SourceCatalogStatus(1, 4)
}
