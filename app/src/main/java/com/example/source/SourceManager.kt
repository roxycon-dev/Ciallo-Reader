package com.example.source

import com.example.source.impl.AliceSwSource
import com.example.source.impl.JsonBookSource
import com.example.source.impl.XbookcnSource
import com.example.source.impl.ManagedComickSource
import com.example.source.js.JsComicSource
import com.example.source.importer.SourceImporter
import com.example.source.storage.SourceStorage
import com.example.source.sync.ManagedSourceCatalogDecoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

class SourceManager(private val storage: SourceStorage? = null) {
    private val sourcesMap = LinkedHashMap<String, BookSource>()
    // Repository-defined sources are a separate ownership layer; native and user sources take precedence.
    private var officialCatalogSources: Map<String, BookSource> = emptyMap()
    private var officialComick: ManagedComickSource? = null
    private var officialPausedIds: Set<String> = emptySet()
    private var unifiedRepoSources: Map<String, BookSource> = emptyMap()
    private var unifiedPausedIds: Set<String> = emptySet()
    private var unifiedRemovedIds: Set<String> = emptySet()
    private val _pausedOfficialSourceIds = MutableStateFlow<Set<String>>(emptySet())
    internal val pausedOfficialSourceIds = _pausedOfficialSourceIds.asStateFlow()
    private val enabledStatesMap = mutableMapOf<String, Boolean>()
    private val customJsonsMap = mutableMapOf<String, String>()

    private val _allSources = MutableStateFlow<List<BookSource>>(emptyList())
    val allSources: StateFlow<List<BookSource>> = _allSources.asStateFlow()

    private val _enabledStates = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val enabledStates: StateFlow<Map<String, Boolean>> = _enabledStates.asStateFlow()

    private val _availableSources = MutableStateFlow<List<BookSource>>(emptyList())
    val availableSources: StateFlow<List<BookSource>> = _availableSources.asStateFlow()

    private val _activeSource = MutableStateFlow<BookSource?>(null)
    val activeSource: StateFlow<BookSource?> = _activeSource.asStateFlow()

    private val _ordering = MutableStateFlow(SourceOrdering())
    val ordering = _ordering.asStateFlow()

    private val initialized = AtomicBoolean(false)
    private val mutex = Mutex()
    // Startup repair and a manual refresh may overlap. Serialize their snapshots, not searches.
    private val comicRepositoryMutex = Mutex()
    private var pendingActiveId: String? = null

    suspend fun initialize() {
        if (!initialized.compareAndSet(false, true)) return
        mutex.withLock {
            loadPersistedDataInternal()
        }
    }

    suspend fun loadPersistedData() {
        initialize()
    }

    /** Refresh only local definitions after a portable import; no network installation. */
    suspend fun reloadAfterTransfer() {
        mutex.withLock { loadPersistedDataInternal() }
    }

    private suspend fun loadPersistedDataInternal() {
        storage?.let { store ->
            _ordering.value = store.getSourceOrdering()
            val savedStates = store.getSourceStates()
            enabledStatesMap.putAll(savedStates)
            _enabledStates.value = enabledStatesMap.toMap()

            // Load user-imported custom sources
            val customJsons = store.getCustomSourceJsons()
            customJsons.forEach { (sourceId, jsonStr) ->
                when (val result = SourceImporter.importFromJsonString(jsonStr)) {
                    is SourceResult.Success -> {
                        sourcesMap[sourceId] = result.data
                        customJsonsMap[sourceId] = jsonStr
                    }
                    else -> {}
                }
            }

            val savedActiveId = store.getActiveSourceId()
            // Native and JS sources are registered after preferences have been read.
            pendingActiveId = savedActiveId?.takeIf { it.isNotBlank() && isSourceEnabledInternal(it) }
            updateFlowsInternal()
        }
    }

    suspend fun registerSource(source: BookSource, defaultEnabled: Boolean = true, rawJson: String? = null) {
        mutex.withLock {
            sourcesMap[source.id] = source
            if (!enabledStatesMap.containsKey(source.id)) {
                enabledStatesMap[source.id] = defaultEnabled
                _enabledStates.value = enabledStatesMap.toMap()
            }
            if (rawJson != null) {
                customJsonsMap[source.id] = rawJson
                storage?.saveCustomSourceJson(source.id, rawJson)
            }
            updateFlowsInternal()
            if (_activeSource.value == null && isSourceEnabledInternal(source.id)) {
                setActiveSourceInternal(source.id)
            }
        }
    }

    /**
     * Swaps the repository-created providers as a single validated snapshot. The caller supplies
     * already constructed providers from a committed catalog; a failed fetch must not call this.
     * Defaults are in-memory only, and replacing or dropping an official provider never writes to
     * the user source settings or removes old preference keys.
     */
    internal suspend fun installOfficialCatalogSources(
        sources: List<BookSource>,
        comickReplacement: ManagedComickSource? = null,
        pausedSourceIds: Set<String> = emptySet(),
    ) = mutex.withLock {
        require(pausedSourceIds.all(ManagedSourceCatalogDecoder::isOfficialSourceId))
        val next = LinkedHashMap<String, BookSource>(sources.size)
        for (source in sources) {
            require(ManagedSourceCatalogDecoder.isRepositorySourceId(source.id) ||
                source is com.example.source.sync.ManagedPublicAdapterSource &&
                ManagedSourceCatalogDecoder.isOfficialSourceId(source.id)) {
                "Invalid official repository source ownership"
            }
            require(next.put(source.id, source) == null) { "Duplicate official repository source" }
        }
        val activeId = _activeSource.value?.id
        val sourceIsNowPaused = activeId != null && activeId in pausedSourceIds && !isCustomSource(activeId)
        val missingRepositorySource = activeId != null && activeId in officialCatalogSources && activeId !in next
        val missingComickReplacement = activeId == officialComick?.id && comickReplacement == null
        if (activeId != null && (missingRepositorySource || missingComickReplacement) &&
            activeId !in sourcesMap && isSourceEnabledInternal(activeId)
        ) {
            // A fallback is safe while this source is absent; restore if it returns and the user
            // hasn't since picked a different source or turned this one off.
            pendingActiveId = activeId
        } else if (sourceIsNowPaused && activeId != null && isSourceEnabledInternal(activeId)) {
            pendingActiveId = activeId
        }
        officialCatalogSources = next
        officialPausedIds = pausedSourceIds.toSet()
        officialComick = comickReplacement
        comickReplacement?.id?.let { enabledStatesMap.putIfAbsent(it, true) }
        for (id in next.keys) enabledStatesMap.putIfAbsent(id, true)
        _enabledStates.value = enabledStatesMap.toMap()
        updateFlowsInternal()
    }

    /**
     * Installs verified `v6` unified repository sources. Repository entries supersede built-in
     * implementations for matching IDs (while preserving user-imported custom sources) so source
     * updates, pauses, additions, and removals take effect without updating the APK.
     */
    internal suspend fun installUnifiedRepoSources(
        sources: List<BookSource>,
        pausedIds: Set<String> = emptySet(),
        removedIds: Set<String> = emptySet(),
    ) = mutex.withLock {
        val next = LinkedHashMap<String, BookSource>(sources.size)
        for (source in sources) {
            require(next.put(source.id, source) == null) { "Duplicate unified repository source: ${source.id}" }
        }
        val activeId = _activeSource.value?.id
        val wasFromUnified = activeId != null && (activeId in unifiedRepoSources || activeId in unifiedPausedIds)
        val removedNow = activeId != null && activeId in removedIds && !isCustomSource(activeId)
        val pausedNow = activeId != null && activeId in pausedIds && !isCustomSource(activeId)
        val missingNow = activeId != null && wasFromUnified && activeId !in next && activeId !in sourcesMap
        if (activeId != null && (removedNow || pausedNow || missingNow) && isSourceEnabledInternal(activeId)) {
            pendingActiveId = activeId
        }
        unifiedRepoSources = next
        unifiedPausedIds = pausedIds.toSet()
        unifiedRemovedIds = removedIds.toSet()
        for (id in next.keys) enabledStatesMap.putIfAbsent(id, true)
        _enabledStates.value = enabledStatesMap.toMap()
        updateFlowsInternal()
    }

    /**
     * Publish working cached and bundled sources before waiting on the remote repository.
     * Only a committed, non-empty install represents the complete replacement catalog.
     */
    internal suspend fun syncComicRepository(
        loadCached: suspend () -> List<JsComicSource> = { emptyList() },
        refresh: suspend (List<JsComicSource>) -> List<JsComicSource>
    ): Int = comicRepositoryMutex.withLock {
        val cached = loadCached()
        if (cached.isNotEmpty()) publishComicSources(cached, replace = false)
        val installed = refresh(cached)
        if (installed.isEmpty()) 0 else publishComicSources(installed, replace = true)
    }

    internal suspend fun refreshOneComic(
        id: String, isStillCurrent: () -> Boolean = { true }, refresh: suspend () -> JsComicSource?,
    ): Boolean = comicRepositoryMutex.withLock {
        val item = refresh() ?: return@withLock false
        require(item.id == id && !item.isUserImported)
        publishComicSources(listOf(item), replace = false, isStillCurrent = isStillCurrent) == 1
    }

    private suspend fun publishComicSources(
        sources: List<JsComicSource>, replace: Boolean, isStillCurrent: () -> Boolean = { true },
    ) = mutex.withLock {
        val incoming = sources.filterNot { it.isUserImported }.associateBy { it.id }
        // If the catalog changed while waiting for the manager lock, leave the running provider alone.
        if (!isStillCurrent()) return@withLock 0
        if (incoming.isEmpty()) return@withLock 0
        if (replace) {
            val removed = sourcesMap.values.filterIsInstance<JsComicSource>()
                .filter { !it.isUserImported && it.id !in incoming }
            // A removed key can return in a later catalog. Keep the user's enabled state.
            removed.forEach { sourcesMap.remove(it.id) }
        }
        var published = 0
        for ((id, source) in incoming) {
            val previous = sourcesMap[id]
            if (previous != null && (previous !is JsComicSource || previous.isUserImported)) continue
            sourcesMap[id] = source
            enabledStatesMap.getOrPut(id) { true }
            published++
        }
        _enabledStates.value = enabledStatesMap.toMap()
        updateFlowsInternal()
        published
    }

    suspend fun addSource(source: BookSource) {
        registerSource(source, defaultEnabled = true)
    }

    suspend fun registerCustomSource(source: BookSource, rawJson: String? = null) {
        registerSource(source, defaultEnabled = true, rawJson = rawJson)
    }

    suspend fun unregisterCustomSource(sourceId: String) {
        unregisterSource(sourceId)
    }

    suspend fun unregisterSource(sourceId: String) {
        mutex.withLock {
            if (sourceId !in sourcesMap && sourceId in officialCatalogSources) return@withLock
            if (sourceId == officialComick?.id && effectiveSource(sourceId) === officialComick) return@withLock
            if (pendingActiveId == sourceId) pendingActiveId = null
            sourcesMap.remove(sourceId)
            enabledStatesMap.remove(sourceId)
            _enabledStates.value = enabledStatesMap.toMap()
            customJsonsMap.remove(sourceId)
            storage?.removeCustomSourceJson(sourceId)
            if (_activeSource.value?.id == sourceId) {
                _activeSource.value = _availableSources.value.firstOrNull { it.id != sourceId }
            }
            updateFlowsInternal()
        }
    }

    suspend fun removeSource(sourceId: String) {
        unregisterSource(sourceId)
    }

    suspend fun setActiveSource(sourceId: String) {
        mutex.withLock {
            setActiveSourceInternal(sourceId)
        }
    }

    private suspend fun setActiveSourceInternal(sourceId: String) {
        val source = effectiveSource(sourceId)
        if (source != null && isSourceEnabledInternal(sourceId) && !isOfficiallyPaused(sourceId)) {
            pendingActiveId = null
            _activeSource.value = source
            storage?.saveActiveSourceId(sourceId)
        }
    }

    suspend fun setSourceEnabled(sourceId: String, enabled: Boolean) {
        mutex.withLock {
            if (!enabled && pendingActiveId == sourceId) pendingActiveId = null
            enabledStatesMap[sourceId] = enabled
            _enabledStates.value = enabledStatesMap.toMap()
            storage?.saveSourceState(sourceId, enabled)
            updateFlowsInternal()
            if (!enabled && _activeSource.value?.id == sourceId) {
                _activeSource.value = _availableSources.value.firstOrNull()
                _activeSource.value?.let { setActiveSourceInternal(it.id) }
            }
        }
    }

    fun getSource(id: String): BookSource? {
        return _allSources.value.firstOrNull { it.id == id }
    }

    fun isSourceEnabled(id: String): Boolean {
        return _enabledStates.value[id] ?: true
    }

    private fun isSourceEnabledInternal(id: String): Boolean {
        return enabledStatesMap[id] ?: true
    }

    fun isCustomSource(sourceId: String): Boolean {
        val src = sourcesMap[sourceId]
        return (src is JsonBookSource && src.config.isCustom) ||
            (src is com.example.source.js.JsComicSource && src.isUserImported) || customJsonsMap.containsKey(sourceId)
    }

    suspend fun setSortMode(mode: SourceSortMode) = mutex.withLock {
        updateOrdering(_ordering.value.copy(mode = mode))
    }

    suspend fun saveCustomOrder(ids: List<String>) = mutex.withLock {
        val ordered = ids.distinct().filter { effectiveSource(it) != null }
        updateOrdering(_ordering.value.copy(customIds = ordered))
    }

    suspend fun recordSourceLoad(source: BookSource, elapsedMillis: Long) = mutex.withLock {
        if (effectiveSource(source.id) !== source) return@withLock
        val current = _ordering.value
        val sample = elapsedMillis.coerceIn(1, 120_000)
        val estimate = current.speedMillis[source.id]?.let { (it * 3 + sample) / 4 } ?: sample
        updateOrdering(current.copy(speedMillis = current.speedMillis + (source.id to estimate)))
    }

    private suspend fun updateOrdering(next: SourceOrdering) {
        if (next == _ordering.value) return
        storage?.saveSourceOrdering(next)
        _ordering.value = next
        updateFlowsInternal()
    }

    private fun effectiveSource(id: String): BookSource? {
        val local = sourcesMap[id]
        // Do not replace a user import or another trusted implementation even if its ID collides.
        if (isCustomSource(id)) {
            return local ?: officialCatalogSources[id]
        }
        if (id in unifiedRemovedIds) return null
        // These integrations own the app's browser session and token login.
        if (local is XbookcnSource || local is AliceSwSource) return local
        unifiedRepoSources[id]?.let { return it }
        if (id == officialComick?.id && id !in customJsonsMap &&
            (local == null || local is JsComicSource && !local.isUserImported)
        ) return officialComick
        val managed = officialCatalogSources[id]
        if (managed is com.example.source.sync.ManagedPublicAdapterSource) return managed
        return local ?: managed
    }

    private fun isOfficiallyPaused(id: String): Boolean =
        (id in unifiedPausedIds || (id !in unifiedRepoSources && id in officialPausedIds)) && !isCustomSource(id)

    private fun updateFlowsInternal() {
        val knownIds = LinkedHashSet(sourcesMap.keys)
        knownIds.addAll(unifiedRepoSources.keys)
        knownIds.addAll(officialCatalogSources.keys)
        officialComick?.id?.let(knownIds::add)
        knownIds.removeAll { it in unifiedRemovedIds && !isCustomSource(it) }
        val allList = _ordering.value.applyTo(knownIds.mapNotNull(::effectiveSource))
        _allSources.update { allList }
        _pausedOfficialSourceIds.value = allList.mapNotNull { it.id.takeIf(::isOfficiallyPaused) }.toSet()
        val availableList = allList.filter { isSourceEnabledInternal(it.id) && !isOfficiallyPaused(it.id) }
        _availableSources.update { availableList }
        val restored = pendingActiveId?.let { id -> availableList.firstOrNull { it.id == id } }
        if (restored != null) pendingActiveId = null
        val activeId = _activeSource.value?.id
        _activeSource.value = restored ?: availableList.firstOrNull { it.id == activeId }
            ?: availableList.firstOrNull()
    }
}
