package com.example.source

import com.example.source.impl.JsonBookSource
import com.example.source.js.JsComicSource
import com.example.source.importer.SourceImporter
import com.example.source.storage.SourceStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

class SourceManager(private val storage: SourceStorage? = null) {
    private val sourcesMap = LinkedHashMap<String, BookSource>()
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
            if (_activeSource.value?.id == source.id) _activeSource.value = source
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

    private suspend fun publishComicSources(sources: List<JsComicSource>, replace: Boolean) = mutex.withLock {
        val incoming = sources.filterNot { it.isUserImported }.associateBy { it.id }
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
        val source = sourcesMap[sourceId]
        if (source != null && isSourceEnabledInternal(sourceId)) {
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
        val ordered = ids.distinct().filter(sourcesMap::containsKey)
        updateOrdering(_ordering.value.copy(customIds = ordered))
    }

    suspend fun recordSourceLoad(source: BookSource, elapsedMillis: Long) = mutex.withLock {
        if (sourcesMap[source.id] !== source) return@withLock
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

    private fun updateFlowsInternal() {
        val allList = _ordering.value.applyTo(sourcesMap.values.toList())
        _allSources.update { allList }
        val availableList = allList.filter { isSourceEnabledInternal(it.id) }
        _availableSources.update { availableList }
        val restored = pendingActiveId?.let { id -> availableList.firstOrNull { it.id == id } }
        if (restored != null) pendingActiveId = null
        val activeId = _activeSource.value?.id
        _activeSource.value = restored ?: availableList.firstOrNull { it.id == activeId }
            ?: availableList.firstOrNull()
    }
}
