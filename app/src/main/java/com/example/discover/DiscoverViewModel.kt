package com.example.discover

import com.example.i18n.tr

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.source.*
import com.example.source.js.JsComicSource
import com.example.source.impl.WebNovelSource
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.ManagedPublicAdapterSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import org.json.JSONArray

private const val NOVEL_AGGREGATE_TIMEOUT_MS = 20_000L
private const val NOVEL_BATCH_MS = 50L

data class DiscoverState(val entries: List<DiscoverEntry> = emptyList(), val loading: Boolean = false,
    val more: Set<String> = emptySet(), val errors: Map<String, String> = emptyMap(),
    val notices: Map<String, String> = emptyMap(), val cached: Boolean = false,
    val catalogs: Map<String, DiscoverCatalog> = emptyMap(),
    val websiteActions: Map<String, com.example.source.SourceWebsiteAction> = emptyMap(),
    val pendingSources: Set<String> = emptySet())

class DiscoverViewModel(private val manager: SourceManager, private val store: DiscoverStore, private val partition: DiscoverPartition = DiscoverPartition.COMIC) : ViewModel() {
    private val _state = MutableStateFlow(DiscoverState())
    val state = _state.asStateFlow()
    // Successful requests outlive the lazy item and the detail route. Keep source headers in memory only.
    internal val coverRequests = android.util.LruCache<String, coil.request.ImageRequest>(128)
    internal data class Ranking(val generation: Long, val mode: String, val date: String,
        val page: com.example.source.impl.PixivPage<com.example.source.impl.PixivWork>)
    internal var ranking: Ranking? = null
    internal var tags: Pair<Long, List<com.example.source.impl.PixivTrendingTag>>? = null
    private var job: Job? = null
    private var sources: List<BookSource> = emptyList()
    private var query = DiscoverQuery(DiscoverDimension.UPDATES, "最新")
    private var pages = mutableMapOf<String, Int>()
    private val cursors = mutableMapOf<String, String?>()
    private val cursorHistory = mutableMapOf<String, MutableSet<String>>()
    private val noProgress = mutableMapOf<String, Int>()
    private val windowOffsets = mutableMapOf<String, Int>()
    private val catalogs = mutableMapOf<String, DiscoverCatalog>()
    private var selectedSource = "aggregate"
    private var cacheKey = ""
    private var diskCacheKey = ""
    private val slots = Semaphore(20)
    private val directorySlots = Semaphore(20)
    // A retained partition can otherwise start up to eight extra detail requests
    // per site while the other partition is trying to load its first page.
    private val metadataSlots = Semaphore(4)
    private val metadataActive = MutableStateFlow(true)
    internal fun setMetadataActive(active: Boolean) { metadataActive.value = active }
    private var handledRefreshRequest = 0
    fun consumeRefreshRequest(request: Int): Boolean {
        if (request <= handledRefreshRequest) return false
        handledRefreshRequest = request
        return true
    }
    private data class Session(val state: DiscoverState, val pages: Map<String, Int>, val cursors: Map<String, String?>,
        val history: Map<String, Set<String>>, val progress: Map<String, Int>, val windowOffsets: Map<String, Int>)
    private val sessions = LinkedHashMap<String, Session>(16, .75f, true)
    private val refreshTimes = mutableMapOf<String, Long>()
    private var loadStartedAt = 0L
    private class Provider(val source: BookSource, val token: String?) {
        fun sameAs(other: Provider?) = other != null && other.source === source && other.token == token
    }
    private fun usesOwnDiscovery(source: BookSource): Boolean =
        (source as? JsComicSource)?.repoManaged == true || manager.isCustomSource(source.id)

    private fun discoveryProvider(source: BookSource): BookSource =
        if (usesOwnDiscovery(source) || source is WebNovelSource && source.hasNativeDiscovery) source
        else ManagedSourceCatalogRegistry.current()?.discoveryFor(source.id) ?: source

    private fun catalogToken(source: BookSource) =
        if (source is JsComicSource && source.repoManaged) source.repoScriptDigest
        else if (manager.isCustomSource(source.id)) null
        else ManagedSourceCatalogRegistry.discoveryToken(source.id)

    private fun sourceVersion(source: BookSource) = (source as? JsComicSource)?.version.orEmpty()
    private fun owner(source: BookSource) = Provider(source, catalogToken(source))
    private fun isCurrent(provider: Provider): Boolean {
        val current = manager.availableSources.value.firstOrNull { it.id == provider.source.id && partition.accepts(it) }
            ?: return false
        if (!matchesInstalledProvider(current) || catalogToken(current) != provider.token) return false
        return current === provider.source ||
            (provider.token == null && current !is ManagedPublicAdapterSource && provider.source !is ManagedPublicAdapterSource &&
                sourceVersion(current) == sourceVersion(provider.source))
    }

    private fun matchesInstalledProvider(source: BookSource): Boolean {
        if (usesOwnDiscovery(source)) return true
        val installed = ManagedSourceCatalogRegistry.current() ?: return true
        if (source.id in installed.pausedSourceIds && !manager.isCustomSource(source.id)) return false
        val active = installed.publicSources.firstOrNull { it.id == source.id }
        if (source is ManagedPublicAdapterSource) return active === source
        return active == null || active === source || manager.isCustomSource(source.id)
    }
    private val catalogOwners = mutableMapOf<String, Provider>()
    private val categoryRequests = mutableMapOf<String, Provider>()
    private var activeOwners: Map<String, Provider> = emptyMap()
    private val dynamicResolved = mutableSetOf<String>()
    // Directory loading is independent of the current feed and must survive a
    // concurrent page finishing. Do not persist transient errors in page caches.
    private val _categoryStatus = MutableStateFlow<Map<String, String>>(emptyMap())
    val categoryStatus = _categoryStatus.asStateFlow()
    private val catalogLocks = mutableMapOf<String, Pair<Provider, Mutex>>()
    private fun lockFor(provider: Provider): Mutex {
        val id = provider.source.id
        val previous = catalogLocks[id]
        return if (provider.sameAs(previous?.first)) requireNotNull(previous).second
            else Mutex().also { catalogLocks[id] = provider to it }
    }
    private val viewports = mutableMapOf<String, Pair<Int, Int>>()
    private val metadataJobs = mutableMapOf<String, Job>()
    private val metadataAttempts = LinkedHashMap<Triple<String, String, String?>, Long>()
    private fun enrich(source: BookSource, entries: List<DiscoverEntry>, key: String, generation: Long) {
        if (!source.supportsDiscoverMetadata) return
        val sourceOwner = activeOwners[source.id] ?: return
        val previous = metadataJobs[source.id]
        metadataJobs[source.id] = viewModelScope.launch {
            previous?.join()
            for (entry in entries.filter { serialStatus(it.book.discoverStatus) == SerialStatus.UNKNOWN || it.book.comicInfo?.tags.isNullOrEmpty() }.take(8)) {
                ensureActive()
                if (key != cacheKey || !isCurrent(sourceOwner)) return@launch
                val bookKey = Triple(source.id, entry.book.id, sourceOwner.token)
                if (System.currentTimeMillis() - (metadataAttempts[bookKey] ?: 0L) < 300_000) continue
                val result = try {
                    metadataSlots.withPermit {
                        if (!metadataActive.value) metadataActive.first { it }
                        ensureActive()
                        if (key != cacheKey || !isCurrent(sourceOwner)) return@launch
                        metadataAttempts[bookKey] = System.currentTimeMillis()
                        if (metadataAttempts.size > 500) metadataAttempts.remove(metadataAttempts.keys.first())
                        withTimeout(15_000) { source.getDiscoverMetadata(entry.book.id) }
                    }
                } catch (_: TimeoutCancellationException) { continue }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { continue } // Optional details must not take down a usable feed.
                ensureActive()
                if (result is SourceResult.Success && key == cacheKey && isCurrent(sourceOwner)) {
                    val detail = result.data
                    _state.update { state -> state.copy(entries = state.entries.map { row ->
                        if (row.book.sourceId == source.id && row.book.id == entry.book.id) row.copy(
                            book = row.book.copy(author = detail.author.ifBlank { row.book.author },
                                comicInfo = detail.comicInfo?.copy(
                                    status = detail.comicInfo.status?.takeIf { serialStatus(it) != SerialStatus.UNKNOWN } ?: row.book.comicInfo?.status,
                                    tags = (row.book.comicInfo?.tags.orEmpty() + detail.comicInfo.tags).distinct()) ?: row.book.comicInfo),
                            updatedAt = row.updatedAt ?: DiscoverEngine.parseDate(detail.comicInfo?.updatedAt))
                        else row
                    }) }
                }
            }
            ensureActive()
            if (key == cacheKey && isCurrent(sourceOwner)) {
                rememberSession()
                // In-flight source pages have partial cursor state. fetch() persists
                // the complete batch, including enrichment which arrived early.
                if (!_state.value.loading) persistCurrentPage(generation)
            }
        }
    }
    fun saveViewport(key: String, index: Int, offset: Int) { viewports[key] = index to offset }
    fun viewport(key: String): Pair<Int, Int>? = viewports[key]
    fun loadCategories(sourceId: String) {
        val source = manager.availableSources.value.firstOrNull { it.id == sourceId && partition.accepts(it) } ?: return
        val provider = owner(source)
        if (!isCurrent(provider) || provider.sameAs(categoryRequests[sourceId])) return
        if (sourceId in dynamicResolved && provider.sameAs(catalogOwners[sourceId])) return
        categoryRequests[sourceId] = provider
        _categoryStatus.update { it + (sourceId to "") }
        viewModelScope.launch {
            var failure: String? = null
            try {
                when (val result = directorySlots.withPermit { catalogFor(source, true, provider) }) {
                    is SourceResult.Success -> if (isCurrent(provider))
                        _state.update { it.copy(catalogs = catalogs.toMap()) }
                    is SourceResult.Error -> failure = result.exception.message ?: tr("分类加载失败")
                }
            } catch (_: TimeoutCancellationException) {
                failure = tr("分类加载超时，请稍后重试")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure = tr("分类加载失败，请稍后重试") }
            finally {
                // A category request for the outgoing rules must not clear the incoming
                // revision's loading state or replace its directory.
                if (categoryRequests[sourceId] === provider) {
                    categoryRequests.remove(sourceId)
                    val error = failure?.takeIf { isCurrent(provider) }
                    _categoryStatus.update { if (error == null) it - sourceId else it + (sourceId to error) }
                }
            }
        }
    }

    private suspend fun catalogFor(source: BookSource, resolveDynamic: Boolean, provider: Provider): SourceResult<DiscoverCatalog> =
        lockFor(provider).withLock {
            if (!isCurrent(provider)) return@withLock SourceResult.Error(SourceException.Unknown("Source rules changed"))
            val previous = catalogs[source.id]
            val sameOwner = provider.sameAs(catalogOwners[source.id])
            if (sameOwner && previous != null &&
                (!resolveDynamic || !previous.dynamicCategories || source.id in dynamicResolved))
                return@withLock SourceResult.Success(previous)
            val result = withTimeout(50_000) { discoveryProvider(source).discoverCatalog(resolveDynamic) }
            if (result is SourceResult.Success && isCurrent(provider)) {
                catalogs[source.id] = result.data.withDirectory(previous.takeIf { sameOwner }, resolveDynamic)
                catalogOwners[source.id] = provider
                if (resolveDynamic) {
                    dynamicResolved.add(source.id)
                    _categoryStatus.update { it - source.id }
                } else dynamicResolved.remove(source.id)
            }
            result
        }
    private fun rememberSession() {
        if (cacheKey.isBlank()) return
        sessions[cacheKey] = Session(_state.value.copy(loading = false, pendingSources = emptySet()), pages.toMap(), cursors.toMap(),
            cursorHistory.mapValues { it.value.toSet() }, noProgress.toMap(), windowOffsets.toMap())
        while (sessions.size > 32 || (sessions.size > 1 && sessions.values.sumOf { it.state.entries.size } > 8000))
            sessions.remove(sessions.keys.first { it != cacheKey })
    }

    fun configure(sourceId: String, dimension: DiscoverDimension, range: String, feedId: String? = null,
        categoryId: String? = null, standardCategories: Set<String> = emptySet(), force: Boolean = false, status: String? = null) {
        val nextSources = manager.availableSources.value.filter {
            partition.accepts(it) && (sourceId == "aggregate" || it.id == sourceId) }
        // Registry and SourceManager publish separate events. Never cache an
        // outgoing repo provider's response under the incoming catalog's token.
        if (nextSources.any { !matchesInstalledProvider(it) }) return
        val providers = nextSources.associate { it.id to owner(it) }
        val replaced = activeOwners.any { (id, prior) ->
            val replacement = providers[id]
            !prior.sameAs(replacement) && (prior.token != null || replacement?.token != null ||
                prior.source is ManagedPublicAdapterSource || replacement?.source is ManagedPublicAdapterSource)
        }
        val signature = nextSources.sortedBy { it.id }.joinToString { source ->
            val js = sourceVersion(source)
            val catalogVersion = providers[source.id]?.token?.let { "@$it" }.orEmpty()
            "${source.id}@$js$catalogVersion"
        }
        val window = if (dimension == DiscoverDimension.UPDATES && feedId == null && categoryId == null) DiscoverEngine.rangeStart(range, System.currentTimeMillis()) ?: 0L else 0L
        val pixivSession = nextSources.any { it.id == "pixiv" || it.id == "pixiv_novel" }
        val account = if (pixivSession) com.example.source.impl.PixivStateStore.snapshot().generation else null
        val nextKey = "$account:$sourceId:${dimension.name}:$range:${feedId.orEmpty()}:${categoryId.orEmpty()}:${standardCategories.sorted()}:$signature:$status:$window:v3"
        if (!force && nextKey == cacheKey && (!replaced || !_state.value.loading)) {
            // Recreated providers with the same version/token are equivalent for an
            // already resolved page. Still use the current instance for subsequent pages.
            sources = nextSources
            activeOwners = providers
            return
        }
        val stale = catalogOwners.filterValues { !isCurrent(it) }.keys.toList()
        stale.forEach { id ->
            catalogs.remove(id)
            catalogOwners.remove(id)
            dynamicResolved.remove(id)
        }
        val staleRequests = categoryRequests.filterValues { !isCurrent(it) }.keys.toList()
        staleRequests.forEach { categoryRequests.remove(it) }
        catalogLocks.entries.removeAll { !isCurrent(it.value.first) }
        if (staleRequests.isNotEmpty()) _categoryStatus.update { it - staleRequests.toSet() }
        val sameKeyReplacement = replaced && nextKey == cacheKey
        rememberSession()
        if (sameKeyReplacement) sessions.remove(nextKey)
        job?.cancel()
        metadataJobs.values.forEach { it.cancel() }; metadataJobs.clear()
        sources = nextSources
        activeOwners = providers
        selectedSource = sourceId
        query = DiscoverQuery(dimension, range, feedId = feedId, categoryId = categoryId, includeAdult = true,
            standardCategories = standardCategories, status = status)
        cacheKey = nextKey
        val schema = if (partition == DiscoverPartition.COMIC) "v7" else "v5"
        diskCacheKey = "$sourceId:${dimension.name}:$range:${feedId.orEmpty()}:${categoryId.orEmpty()}:${standardCategories.sorted()}:$signature:${com.example.BuildConfig.VERSION_CODE}:$status:$window:$schema"
        pages.clear(); cursors.clear(); cursorHistory.clear(); noProgress.clear(); windowOffsets.clear()
        val session = sessions[nextKey]
        if (!force && session != null) {
            pages.putAll(session.pages); cursors.putAll(session.cursors); noProgress.putAll(session.progress)
            windowOffsets.putAll(session.windowOffsets)
            cursorHistory.putAll(session.history.mapValues { it.value.toMutableSet() })
            _state.value = session.state.copy(catalogs = catalogs.toMap())
            val missing = sources.filter { it.id !in pages && it.id !in session.state.errors }
            if (missing.isNotEmpty()) job = viewModelScope.launch { fetch(missing, append = true) }
            return
        }
        val previousRows = session?.state?.entries.orEmpty()
        _state.value = DiscoverState(entries = previousRows, loading = true, catalogs = catalogs.toMap(),
            pendingSources = providers.keys)
        loadStartedAt = System.currentTimeMillis()
        val key = diskCacheKey
        val generation = store.generation
        val owners = providers.values.toList()
        job = viewModelScope.launch {
            val now = System.currentTimeMillis()
            val start = if (dimension == DiscoverDimension.UPDATES && feedId == null && categoryId == null) DiscoverEngine.rangeStart(range, now) else null
            val snapshot = if (!pixivSession && !sameKeyReplacement && store.flag("cache")) withContext(Dispatchers.IO) { store.readPage(key) } else null
            if (owners.any { !isCurrent(it) }) return@launch
            val saved = snapshot?.takeIf { generation == store.generation }?.entries.orEmpty()
            val cached = previousRows.ifEmpty { saved }.filter { e -> sources.any { it.id == e.book.sourceId } &&
                (start == null || (e.updatedAt != null && e.updatedAt >= start && e.updatedAt <= now)) }
            val navigation = if (!force && saved.isNotEmpty()) snapshot?.navigation else null
            if (navigation != null && cached.size == saved.size && navigation.optInt("entryCount", -1) == saved.size && restoreNavigation(navigation)) {
                val preResolved = preResolveCachedCovers(cached, sources)
                if (owners.any { !isCurrent(it) }) return@launch
                _state.value = DiscoverState(entries = preResolved, cached = true, more = sources.map { it.id }.filter { navigation.optJSONArray("more")?.let { rows -> (0 until rows.length()).any { i -> rows.getString(i) == it } } == true }.toSet(), catalogs = catalogs.toMap())
                rememberSession()
                return@launch
            }
            val preResolvedCached = if (cached.isNotEmpty()) preResolveCachedCovers(cached, sources) else cached
            if (owners.any { !isCurrent(it) }) return@launch
            _state.value = _state.value.copy(entries = preResolvedCached, cached = preResolvedCached.isNotEmpty(), catalogs = catalogs.toMap())
            fetch(sources, append = false, generation = generation)
        }
    }

    private suspend fun preResolveCachedCovers(entries: List<DiscoverEntry>, active: List<BookSource>): List<DiscoverEntry> {
        if (entries.isEmpty()) return entries
        val jsById = active.filterIsInstance<JsComicSource>().associateBy { it.id }
        if (jsById.isEmpty()) return entries
        return withContext(Dispatchers.IO) {
            val coverByBookKey = HashMap<Pair<String, String>, String?>()
            entries.groupBy { it.book.sourceId }.forEach { (srcId, group) ->
                val js = jsById[srcId] ?: return@forEach
                val resolved = runCatching { js.preResolveCovers(group.map { it.book }) }.getOrNull() ?: return@forEach
                resolved.forEach { b -> coverByBookKey[b.sourceId to b.id] = b.cover }
            }
            if (coverByBookKey.isEmpty()) entries
            else entries.map { entry ->
                val updatedCover = coverByBookKey[entry.book.sourceId to entry.book.id]
                if (updatedCover != null && updatedCover != entry.book.cover) {
                    entry.copy(book = entry.book.copy(cover = updatedCover))
                } else entry
            }
        }
    }

    fun refresh() {
        val now = System.currentTimeMillis()
        if (job?.isActive == true && now - loadStartedAt < 6_000L) return
        if (now - (refreshTimes[cacheKey] ?: 0L) < 600L) return
        refreshTimes[cacheKey] = now
        job?.cancel()
        configure(selectedSource, query.dimension, query.range, query.feedId, query.categoryId, query.standardCategories, force = true, status = query.status)
    }
    fun more() {
        if (_state.value.loading || _state.value.more.isEmpty()) return
        val targets = sources.filter { it.id in _state.value.more && it.id !in _state.value.errors }
        if (targets.isEmpty()) return
        job = viewModelScope.launch { fetch(targets, append = true) }
    }
    fun retry() {
        if (_state.value.loading) return
        val targets = sources.filter { it.id in _state.value.errors }
        if (targets.isEmpty()) return
        job = viewModelScope.launch { fetch(targets, append = true) }
    }
    private suspend fun requestPage(source: BookSource, provider: Provider, requested: DiscoverQuery,
        page: Int, windowStart: Long?): SourceResult<DiscoverPage> {
        val picks = selectedSource == "aggregate" &&
            requested.feedId == "native" && requested.categoryId == null
        // A named chart or recommendation stays the selected list. Standard genre
        // chips filter that list locally instead of swapping in a category page.
        // MangaDex natively combines tag IDs with its own ranking/updates API.
        val keepList = partition == DiscoverPartition.COMIC && source.id != "mangadex" && (picks ||
            (requested.feedId != null && requested.feedId != "native") ||
            (requested.feedId == null && requested.dimension == DiscoverDimension.RANKING))
        val dynamic = (!keepList && requested.standardCategories.isNotEmpty()) ||
            requested.categoryId?.startsWith("dynamic:") == true
        if (!provider.sameAs(catalogOwners[source.id]) || (dynamic && source.id !in dynamicResolved && catalogs[source.id]?.dynamicCategories == true)) {
            val directory = directorySlots.withPermit { catalogFor(source, dynamic, provider) }
            // A failed category resolution cannot be replaced with the default feed.
            if (dynamic && directory is SourceResult.Error) throw directory.exception
        }
        val catalog = catalogs[source.id]
        val routes = if (!keepList && requested.categoryId == null)
            catalog?.routes(requested.standardCategories).orEmpty() else emptyList()
        val adapter = discoveryProvider(source)
        val repoNative = adapter is ManagedPublicAdapterSource && requested.feedId == "native" &&
            requested.categoryId == null
        val repoPicks = picks && repoNative
        val recommended = catalog?.feeds?.firstOrNull { it.kind == "recommend" }
        val feed = when {
            picks && source is JsComicSource -> "recommend"
            picks && recommended != null -> recommended.id
            repoNative && !repoPicks -> catalog?.feeds?.firstOrNull()?.id ?: requested.feedId
            else -> requested.feedId
        }
        // Most sites have one latest list. The aggregate date controls can
        // use that list when the source provides trustworthy update times.
        val requestRange = if (windowStart != null && catalog?.declared == true &&
            (selectedSource == "aggregate" || catalog.dated) &&
            requested.range !in catalog.capabilities["updates"].orEmpty()) "最新" else requested.range
        return if (repoPicks && recommended == null)
            SourceResult.Success(DiscoverPage(supported = false, catalog = catalog, notice = tr("该站未提供独立推荐")))
        else if (picks && catalog?.declared == true && catalog.feeds.isNotEmpty() &&
            catalog.feeds.none { it.kind == "recommend" || it.kind == null })
            SourceResult.Success(DiscoverPage(supported = false, catalog = catalog, notice = tr("该站未提供独立推荐")))
        else if (requested.feedId == null && requested.categoryId == null && catalog?.supports(requested.dimension, requestRange) == false &&
            (catalog.explicit || (catalog.feeds.isEmpty() && catalog.categories.isEmpty() && catalog.capabilities.isNotEmpty())))
            SourceResult.Success(DiscoverPage(supported = false, catalog = catalog))
        else withTimeout(50_000) {
            val offset = if (windowStart != null) windowOffsets[source.id] ?: 0
                else if (page > 1) _state.value.entries.count { it.book.sourceId == source.id } else 0
            adapter.discover(requested.copy(range = requestRange, page = page, feedId = feed, cursor = cursors[source.id],
                categoryIds = routes, offset = offset))
        }
    }

    private data class PageResult(val id: String, val page: Int, val result: SourceResult<DiscoverPage>)

    private suspend fun fetch(
        targets: List<BookSource>, append: Boolean, generation: Long = store.generation
    ) = coroutineScope {
        val key = cacheKey
        val requested = query
        val owners = activeOwners
        val now = System.currentTimeMillis()
        val windowStart = if (requested.dimension == DiscoverDimension.UPDATES && requested.feedId == null &&
            requested.categoryId == null) DiscoverEngine.rangeStart(requested.range, now) else null
        loadStartedAt = now
        val pending = targets.mapTo(linkedSetOf()) { it.id }
        _state.update { it.copy(loading = true, pendingSources = pending.toSet()) }
        val aggregateNovels = partition == DiscoverPartition.NOVEL && selectedSource == "aggregate" && owners.size > 1
        val completed = Channel<PageResult>(targets.size)
        targets.forEach { source -> launch {
            val page = (pages[source.id] ?: 0) + 1
            val provider = owners.getValue(source.id)
            val result = try {
                // Queueing behind other sites must not consume this site's network budget.
                slots.withPermit {
                    if (aggregateNovels) withTimeout(NOVEL_AGGREGATE_TIMEOUT_MS) {
                        requestPage(source, provider, requested, page, windowStart)
                    } else requestPage(source, provider, requested, page, windowStart)
                }
            } catch (_: TimeoutCancellationException) {
                SourceResult.Error(SourceException.NetworkError(tr("连接较慢，请稍后重试")))
            } catch (e: CancellationException) {
                // An adapter may cancel just its own request. The collector must still
                // receive one terminal result unless the entire query was cancelled.
                this@coroutineScope.ensureActive()
                SourceResult.Error(SourceException.NetworkError(tr("请求已取消"), e))
            } catch (e: SourceException) {
                SourceResult.Error(e)
            } catch (e: Exception) {
                SourceResult.Error(SourceException.Unknown(e.message ?: "网络异常", e))
            }
            completed.trySend(PageResult(source.id, page, result))
        } }
        val errors = if (append) _state.value.errors.toMutableMap() else mutableMapOf()
        val websiteActions = if (append) _state.value.websiteActions.toMutableMap() else mutableMapOf()
        val notices = if (append) _state.value.notices.toMutableMap() else mutableMapOf()
        val more = if (append) _state.value.more.toMutableSet() else mutableSetOf()
        while (pending.isNotEmpty()) {
            val first = completed.receive()
            // Show the first useful page immediately. Group bursts of notices, failures
            // and later pages so that they do not each re-sort and redraw the grid.
            val firstPage = first.result.getOrNull()
            if (aggregateNovels && pending.size > 1 &&
                (_state.value.entries.isNotEmpty() || firstPage?.supported != true || firstPage.entries.isEmpty())) {
                delay(NOVEL_BATCH_MS)
            }
            ensureActive()
            if (key != cacheKey || owners.values.any { !isCurrent(it) }) return@coroutineScope
            val receivedAt = System.currentTimeMillis()
            // Start from the latest state so metadata that arrived during the wait survives.
            val previous = _state.value.entries
            val replacements = mutableMapOf<String, List<DiscoverEntry>>()
            val toEnrich = mutableMapOf<String, List<DiscoverEntry>>()
            var response = first
            while (true) {
                val (id, page, result) = response
                pending.remove(id)
                when (result) {
                    is SourceResult.Success -> {
                        pages[id] = page
                        val data = result.data
                        if (windowStart != null) windowOffsets[id] = (windowOffsets[id] ?: 0) + data.entries.size
                        val entries = if (windowStart == null) data.entries
                            else data.entries.filter { it.updatedAt?.let { date -> date in windowStart..receivedAt } == true }
                        val missingDates = windowStart != null && data.entries.isNotEmpty() && data.entries.none { it.updatedAt != null }
                        val oldRows = previous.filter { it.book.sourceId == id }
                        val oldIds = oldRows.mapTo(hashSetOf()) { it.book.id }
                        val fresh = entries.any { it.book.id !in oldIds }
                        noProgress[id] = if (fresh || page == 1) 0 else (noProgress[id] ?: 0) + 1
                        val incoming = if (data.supported) entries else emptyList()
                        if (incoming.isNotEmpty() || (page == 1 && oldRows.isNotEmpty())) {
                            replacements[id] = if (page == 1) incoming else incoming + oldRows
                        }
                        if (incoming.isNotEmpty()) toEnrich[id] = incoming
                        data.catalog?.let { next -> catalogs[id] = next.withDirectory(catalogs[id]) }
                        errors.remove(id)
                        websiteActions.remove(id)
                        if (!data.supported) notices[id] = data.notice ?: com.example.i18n.tr("该站未提供当前榜单或时间范围")
                        else if (!data.notice.isNullOrBlank()) notices[id] = data.notice
                        else if (missingDates && oldIds.isEmpty()) notices[id] = tr("该站本页未提供可确认的更新时间")
                        else if (entries.isEmpty() && oldIds.isEmpty() && (!data.hasMore || windowStart != null)) notices[id] = tr("该站当前条件没有作品")
                        else notices.remove(id)
                        val repeatedCursor = data.nextCursor?.let { !cursorHistory.getOrPut(id) { mutableSetOf() }.add(it) } == true
                        cursors[id] = data.nextCursor
                        val stalled = (noProgress[id] ?: 0) >= 2 || repeatedCursor
                        if (data.hasMore && data.supported && !stalled) more.add(id) else more.remove(id)
                    }
                    is SourceResult.Error -> {
                        errors[id] = result.exception.message ?: "加载失败"
                        val action = (result.exception as? SourceException.NetworkError)?.websiteAction
                        if (action == null) websiteActions.remove(id) else websiteActions[id] = action
                    }
                }
                response = completed.tryReceive().getOrNull() ?: break
            }
            // A failed refresh leaves that site's last rows intact. Empty/error-only
            // batches reuse the list, including its identity for Compose.
            val rows = if (replacements.isEmpty()) previous else
                (previous.filterNot { it.book.sourceId in replacements } + replacements.values.flatten())
                    .distinctBy { it.book.sourceId to it.book.id }
                    .sortedWith(compareBy<DiscoverEntry> { it.book.sourceId }.thenBy { it.nativeOrder ?: Int.MAX_VALUE })
            _state.value = DiscoverState(rows, pending.isNotEmpty(), more.toSet(), errors.toMap(), notices.toMap(),
                errors.isNotEmpty() && rows.isNotEmpty(), catalogs.toMap(), websiteActions.toMap(), pending.toSet())
            toEnrich.forEach { (id, entries) ->
                sources.firstOrNull { it.id == id }?.let { enrich(it, entries, key, generation) }
            }
        }
        completed.close()
        if (targets.isEmpty()) _state.update { it.copy(loading = false) }
        rememberSession()
        persistCurrentPage(generation)
    }

    private suspend fun persistCurrentPage(generation: Long) {
        // Capture all query-specific data together on the model's dispatcher.
        val rows = _state.value.entries
        if (rows.isNotEmpty() && sources.none { it.id == "pixiv" || it.id == "pixiv_novel" } && store.flag("cache")) {
            store.persistPage(diskCacheKey, rows, navigationSnapshot(), generation)
        }
    }

    private fun navigationSnapshot(): JSONObject = JSONObject().put("entryCount", _state.value.entries.size).put("pages", JSONObject(pages.toMap()))
        .put("cursors", JSONObject(cursors.filterValues { it != null })).put("more", JSONArray(_state.value.more.toList()))
        .put("history", JSONObject().apply { cursorHistory.forEach { (id, values) -> put(id, JSONArray(values.toList())) } })
        .put("progress", JSONObject(noProgress.toMap()))
        .put("windowOffsets", JSONObject(windowOffsets.toMap()))
        .put("catalogs", JSONObject().apply { catalogs.forEach { (id, catalog) -> put(id, JSONObject()
            .put("feeds", JSONArray(catalog.feeds.map { JSONObject().put("id", it.id).put("label", it.label)
                .put("kind", it.kind).put("range", it.range).put("legacyId", it.legacyId) }))
            .put("categories", JSONArray(catalog.categories.map { JSONObject().put("id", it.id).put("label", it.label).put("group", it.group) }))
            .put("capabilities", JSONObject().apply { catalog.capabilities.forEach { (kind, ranges) -> put(kind, JSONArray(ranges)) } })
            .put("dynamic", catalog.dynamicCategories).put("explicit", catalog.explicit).put("declared", catalog.declared).put("dated", catalog.dated).put("statuses", JSONArray(catalog.statuses))) } })

    /** Only complete pages can be resumed. Old entry-only caches still revalidate. */
    private fun restoreNavigation(json: JSONObject): Boolean = runCatching {
        val savedPages = json.getJSONObject("pages")
        if (sources.any { !savedPages.has(it.id) }) return@runCatching false
        val savedCatalogs = json.getJSONObject("catalogs")
        sources.forEach { source ->
            val c = savedCatalogs.getJSONObject(source.id)
            val feeds = c.getJSONArray("feeds"); val categories = c.getJSONArray("categories"); val capabilities = c.getJSONObject("capabilities")
            val saved = DiscoverCatalog(
                feeds = (0 until feeds.length()).map { i ->
                    val feed = feeds.getJSONObject(i)
                    fun field(key: String) = feed.optString(key).takeUnless { it.isBlank() || it == "null" }
                    DiscoverFeed(feed.getString("id"), feed.getString("label"), field("kind"), field("range"), field("legacyId"))
                },
                categories = (0 until categories.length()).map { i -> categories.getJSONObject(i).let { DiscoverNativeCategory(it.getString("id"), it.getString("label"), it.optString("group")) } },
                dynamicCategories = c.optBoolean("dynamic"), explicit = c.optBoolean("explicit"), declared = c.optBoolean("declared"), dated = c.optBoolean("dated"),
                statuses = c.optJSONArray("statuses")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
                capabilities = capabilities.keys().asSequence().associateWith { kind -> capabilities.getJSONArray(kind).let { a -> (0 until a.length()).map { a.getString(it) } } })
            // A cached list's older directory must not replace a newer live discovery.
            catalogs[source.id] = catalogs[source.id] ?: saved
            activeOwners[source.id]?.let { catalogOwners[source.id] = it }
            pages[source.id] = savedPages.getInt(source.id)
            noProgress[source.id] = json.optJSONObject("progress")?.optInt(source.id) ?: 0
            json.optJSONObject("windowOffsets")?.takeIf { it.has(source.id) }?.let { windowOffsets[source.id] = it.getInt(source.id) }
            json.optJSONObject("history")?.optJSONArray(source.id)?.let { a -> cursorHistory[source.id] = (0 until a.length()).map { a.getString(it) }.toMutableSet() }
            cursors[source.id] = json.optJSONObject("cursors")?.optString(source.id)?.takeIf { it.isNotBlank() }
        }
        true
    }.getOrDefault(false)
}
