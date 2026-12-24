package com.example.source.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SourceCatalogStatus(
    val revision: Int,
    val managedSourceCount: Int,
    val appliedRuleCount: Int = 0,
    val repositorySourceCount: Int = 0,
    val displayVersion: String? = null,
)
internal data class SourceCatalogRefresh(val installed: SourceCatalogStatus, val changed: Boolean)

internal interface SourceCatalogSyncBackend {
    suspend fun restore(): SourceCatalogStatus?
    /** Return null when automatic sync was disabled before committing. */
    suspend fun refresh(stillRequested: () -> Boolean): SourceCatalogRefresh?
}

internal interface SourceCatalogSyncPreferences {
    fun loadAutoSync(): Boolean
    fun saveAutoSync(enabled: Boolean)
    fun lastCheckedAt(): Long?
    fun saveLastCheckedAt(value: Long)
}

internal class SourceCatalogSyncException(val failure: SourceCatalogSyncFailure) : Exception()

/**
 * One controller per App process. Scope is confined to the main dispatcher for launch/toggle
 * ordering. Transport, verification and disk work are delegated to an IO backend.
 */
internal class SourceCatalogSyncController(
    private val scope: CoroutineScope,
    private val backend: SourceCatalogSyncBackend,
    private val preferences: SourceCatalogSyncPreferences,
    private val elapsedMillis: () -> Long,
    private val wallMillis: () -> Long,
    private val launchDelayMillis: Long = 800,
    private val autoWindowMillis: Long = 15 * 60_000L,
    private val failedAutoWindowMillis: Long = 60_000L
) {
    private val _autoSync = MutableStateFlow(runCatching { preferences.loadAutoSync() }.getOrDefault(false))
    val autoSync = _autoSync.asStateFlow()
    private val _state = MutableStateFlow(
        SourceCatalogSyncUiState(lastCheckedAtMillis = runCatching { preferences.lastCheckedAt() }.getOrNull())
    )
    val state = _state.asStateFlow()

    private val restoreMutex = Mutex()
    private var restored = false
    private var delayedAutomatic: Job? = null
    private var check: Job? = null
    private var demand: Demand? = null
    private var lastAutomaticOrManual: Long? = null
    private var lastFailed = false

    private class Demand(@Volatile var manual: Boolean)

    /** Cache loading has no network component and can start before sources become available. */
    suspend fun restoreCached() = restoreMutex.withLock {
        if (restored) return@withLock
        val cached = try {
            backend.restore()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // A broken local snapshot is not allowed to prevent a later verification attempt.
            null
        }
        if (cached != null) {
            _state.update {
                it.copy(
                    revision = cached.revision,
                    managedSourceCount = cached.managedSourceCount,
                    appliedRuleCount = cached.appliedRuleCount,
                    repositorySourceCount = cached.repositorySourceCount,
                    displayVersion = cached.displayVersion,
                )
            }
        }
        restored = true
    }

    fun onAppOpened() {
        scope.launch {
            if (delayedAutomatic?.isActive == true) return@launch
            delayedAutomatic = launch {
                delay(launchDelayMillis)
                startIfNeeded(manual = false)
            }
        }
    }

    /**
     * First-run bootstrap: when no verified source catalog exists locally yet, immediately fetch
     * the remote repository so the app stays free of embedded sources while populating on launch.
     */
    fun ensureInitialSync() {
        scope.launch {
            restoreCached()
            if (_state.value.revision == null) {
                delayedAutomatic?.cancel()
                startIfNeeded(manual = true)
            }
        }
    }

    fun setAutoSync(enabled: Boolean) {
        scope.launch {
            if (enabled == _autoSync.value) return@launch
            preferences.saveAutoSync(enabled)
            _autoSync.value = enabled
            if (!enabled) {
                delayedAutomatic?.cancel()
            } else {
                startIfNeeded(manual = false, ignoreCooldown = true)
            }
        }
    }

    fun syncNow() {
        scope.launch { startIfNeeded(manual = true) }
    }

    private fun startIfNeeded(manual: Boolean, ignoreCooldown: Boolean = false) {
        if (check?.isActive == true) {
            if (manual) demand?.manual = true
            return
        }
        if (!manual) {
            if (!_autoSync.value) return
            val since = lastAutomaticOrManual?.let { elapsedMillis() - it }
            val window = if (lastFailed) failedAutoWindowMillis else autoWindowMillis
            if (!ignoreCooldown && since != null && since in 0 until window) return
        }
        val request = Demand(manual)
        demand = request
        check = scope.launch {
            try {
                restoreCached()
                val previous = _state.value
                _state.value = previous.copy(phase = SourceCatalogSyncPhase.Checking, failure = null)
                try {
                    var result = backend.refresh { request.manual || _autoSync.value }
                    // A tap made just as an old automatic request stopped must still be honoured.
                    if (result == null && request.manual) result = backend.refresh { true }
                    if (result == null) {
                        _state.value = previous
                        return@launch
                    }
                    val checkedAt = wallMillis()
                    runCatching { preferences.saveLastCheckedAt(checkedAt) }
                    lastAutomaticOrManual = elapsedMillis()
                    lastFailed = false
                    _state.value = SourceCatalogSyncUiState(
                        phase = if (result.changed) SourceCatalogSyncPhase.Updated else SourceCatalogSyncPhase.UpToDate,
                        revision = result.installed.revision,
                        lastCheckedAtMillis = checkedAt,
                        managedSourceCount = result.installed.managedSourceCount,
                        appliedRuleCount = result.installed.appliedRuleCount,
                        repositorySourceCount = result.installed.repositorySourceCount,
                        displayVersion = result.installed.displayVersion,
                    )
                } catch (cancellation: CancellationException) {
                    _state.value = previous
                    throw cancellation
                } catch (error: Exception) {
                    if (!request.manual && !_autoSync.value) {
                        _state.value = previous
                        return@launch
                    }
                    val checkedAt = wallMillis()
                    runCatching { preferences.saveLastCheckedAt(checkedAt) }
                    lastAutomaticOrManual = elapsedMillis()
                    lastFailed = true
                    _state.value = previous.copy(
                        phase = SourceCatalogSyncPhase.Failed,
                        lastCheckedAtMillis = checkedAt,
                        failure = (error as? SourceCatalogSyncException)?.failure ?: SourceCatalogSyncFailure.Unavailable
                    )
                }
            } finally {
                demand = null
            }
        }
    }
}
