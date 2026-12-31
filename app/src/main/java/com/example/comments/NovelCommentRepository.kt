package com.example.comments

import android.content.Context
import com.example.source.ComicSource
import com.example.source.SourceException
import com.example.source.SourceManager
import com.example.source.SourceResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.io.File

class NovelCommentRepository(
    private val bindings: CommentBindingStore,
    private val cache: CommentCacheStore,
    providers: Collection<NovelCommentProvider>,
    private val nativeSource: (String) -> ComicSource? = { null },
    private val enabled: () -> Boolean = { true },
    private val autoMatch: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
    private val providerEnabled: (String) -> Boolean = { true },
    internal val secretStore: CommentSecretStore? = null,
    private val aggregateEnabled: () -> Boolean = { false },
    private val networkDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val anchorDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val healthRegistry = ProviderHealthRegistry(now)
    val openCircuitProviders = healthRegistry.openProviders

    private val providerMap = providers.associateBy { it.id }
    val providerDescriptors: List<CommentProviderDescriptor> = providerMap.values.filter { it.supportsAutoMatch }.map {
        CommentProviderDescriptor(it.id, it.name)
    }
    fun providerDescriptors(isComic: Boolean = false): List<CommentProviderDescriptor> =
        if (isComic) providerDescriptors.sortedBy { it.id !in COMIC_AUTO_MATCH_PROVIDERS } else providerDescriptors

    fun novelProviderDescriptors(): List<CommentProviderDescriptor> =
        providerDescriptors.filter { it.id !in COMIC_AUTO_MATCH_PROVIDERS || it.id == "douban" }

    fun comicProviderDescriptors(): List<CommentProviderDescriptor> =
        providerDescriptors.filter { it.id in COMIC_AUTO_MATCH_PROVIDERS }

    fun isProviderEnabled(providerId: String): Boolean = providerEnabled(providerId)
    suspend fun isProviderLoggedIn(providerId: String): Boolean {
        if (providerId == "weread") weReadProvider?.let { return it.isWebLoggedIn() }
        val spec = CommentLoginTarget.forProvider(providerId)?.spec ?: return secretStore?.hasCookies(providerId) == true
        return spec.isLoggedIn(parseCookieMap(secretStore?.readCookies(providerId)))
    }
    private val searchLocks = providerMap.mapValues { Mutex() }
    internal val providerRevisions = cache.providerRevisions
    internal val weReadProvider get() = providerMap["weread"] as? WeReadCommentProvider
    private val locks = Array(32) { Mutex() }
    private val providerLocks = providerMap.mapValues { Array(16) { Mutex() } }
    private fun lock(key: String): Mutex {
        val stripe = providerLocks[JSONArray(key).optString(1)] ?: locks
        return stripe[(key.hashCode() and Int.MAX_VALUE) % stripe.size]
    }

    private class RecentValues<T> {
        private data class Entry<T>(val expiresAt: Long, val revision: Long, val value: T)
        private val entries = LinkedHashMap<String, Entry<T>>(16, 0.75f, true)
        @Synchronized fun get(key: String, now: Long, revision: Long): T? {
            val entry = entries[key] ?: return null
            if (entry.expiresAt > now && entry.revision == revision) return entry.value
            return null
        }
        @Synchronized fun put(key: String, value: T, expiresAt: Long, revision: Long) {
            if (entries[key]?.revision?.let { it > revision } == true) return
            entries[key] = Entry(expiresAt, revision, value)
            if (entries.size > 64) entries.remove(entries.keys.first())
        }
        @Synchronized fun take(key: String, now: Long, revision: Long): T? =
            get(key, now, revision).also { entries.remove(key) }
        @Synchronized fun remove(key: String) { entries.remove(key) }
        @Synchronized fun removeWhere(predicate: (String) -> Boolean) { entries.keys.removeAll(predicate) }
    }

    private val searches = RecentValues<SourceResult<List<CommentRemoteBook>>>()
    private val catalogues = RecentValues<SourceResult<List<CommentRemoteChapter>>>()
    private val failures = RecentValues<SourceResult.Error>()
    private val guestWeReadChecks = RecentValues<Boolean>()
    private val autoBindingUpgrades = RecentValues<AutoBindingUpgrade>()
    private val discoverySuggestions = RecentValues<List<CommentRemoteBook>>()

    internal fun cachedDiscoverySuggestions(localBookKey: String): List<CommentRemoteBook> =
        discoverySuggestions.get(localBookKey, now(), 0).orEmpty().filter { providerEnabled(it.providerId) }

    internal data class AutoBindingUpgrade(val previous: CommentSourceBinding, val current: CommentSourceBinding)

    internal fun takeAutoBindingUpgrade(binding: CommentSourceBinding): AutoBindingUpgrade? =
        autoBindingUpgrades.take(binding.localBookKey, now(), 0)?.takeIf { it.current == binding }

    internal suspend fun undoAutoBindingUpgrade(upgrade: AutoBindingUpgrade): Boolean =
        bindings.replaceIfAuto(upgrade.current, upgrade.previous.copy(manual = true))?.let {
            it.manual && it.providerId == upgrade.previous.providerId && it.remoteBookId == upgrade.previous.remoteBookId
        } == true

    internal fun cachedGuestWeReadAlternative(bookTitle: String, author: String): CommentRemoteBook? {
        val queries = CommentMatcher.searchQueries(bookTitle, author)
        val candidates = GUEST_WEREAD_ALTERNATIVES.flatMap { id ->
            val provider = providerMap[id]
            if (provider == null || !available(provider)) emptyList()
            else queries.flatMap { query ->
                searches.get(key("search", id, query.take(150)), now(), cache.revision(id))?.getOrNull().orEmpty()
            }
        }
        return CommentMatcher.chooseBook(bookTitle, author, candidates)
    }

    suspend fun resolveBinding(
        localBookKey: String, bookTitle: String, author: String, nativeSourceId: String?, nativeBookId: String?,
        isComic: Boolean = false,
    ): CommentSourceBinding? = withContext(Dispatchers.IO) {
        resolve(localBookKey, bookTitle, author, nativeSourceId, nativeBookId, isComic = isComic)?.binding
    }

    private data class Resolution(
        val binding: CommentSourceBinding, val native: ComicSource? = null, val defaultNative: Boolean = false,
    )

    private suspend fun resolve(
        localBookKey: String, bookTitle: String, author: String, nativeSourceId: String?, nativeBookId: String?,
        preferNative: Boolean = true, isComic: Boolean = false, forceRefresh: Boolean = false,
        allowAutoMatch: Boolean = true, localChapters: List<String> = emptyList(),
    ): Resolution? {
        if (!enabled()) return null
        if (isComic) return resolveComic(localBookKey, bookTitle, author, nativeSourceId, nativeBookId, forceRefresh)
        suspend fun resolveSaved(binding: CommentSourceBinding): Resolution? {
            val name = providerMap[binding.providerId]?.name
            val saved = if (name != null && name != binding.providerName) binding.copy(providerName = name) else binding
            // An explicit unbind suppresses default/automatic matching until the user binds again.
            if (!saved.disabled && saved.providerId.isBlank()) return null
            if (!saved.disabled && providerEnabled(saved.providerId) &&
                saved.providerId == nativeSourceId && saved.remoteBookId == nativeBookId &&
                saved.chapterOffset == 0) {
                val source = findNative(saved.providerId)
                if (source != null) return Resolution(saved, source)
            }
            return Resolution(saved)
        }
        val weReadLoggedIn = allowAutoMatch && isProviderLoggedIn("weread")
        if (allowAutoMatch) bindings.get(localBookKey)?.let { saved ->
            val current = if (!saved.manual && !saved.disabled && saved.providerId == "weread" &&
                !weReadLoggedIn && autoMatch() && bookTitle.isNotBlank() &&
                bindings.getSet(localBookKey)?.sources?.size == 1
            ) upgradeGuestWeReadBinding(saved, bookTitle, author) else saved
            return current?.let { resolveSaved(it) }
        }
        if (preferNative && !nativeSourceId.isNullOrBlank() && !nativeBookId.isNullOrBlank()) {
            val directProvider = when (nativeSourceId) {
                "qidian", "ihuaben" -> providerMap[nativeSourceId]
                "wenku8_library" -> providerMap["wenku8"]
                else -> null
            }
            if (directProvider != null && available(directProvider) && isNumericCommentId(nativeBookId)) {
                return Resolution(CommentSourceBinding(localBookKey, directProvider.id, directProvider.name,
                    nativeBookId, bookTitle, author), defaultNative = true)
            }
            if (!providerEnabled(nativeSourceId)) {
                val name = providerMap[nativeSourceId]?.name ?: nativeSource(nativeSourceId)?.name ?: nativeSourceId
                return Resolution(CommentSourceBinding(localBookKey, nativeSourceId, name, nativeBookId, bookTitle, author))
            }
            val source = findNative(nativeSourceId)
            if (source != null) return Resolution(
                CommentSourceBinding(localBookKey, source.id, source.name, nativeBookId, bookTitle, author), source,
                defaultNative = true,
            )
        }
        if (!allowAutoMatch || !autoMatch() || bookTitle.isBlank()) return null
        val active = autoMatchCandidates(bookTitle, author, forceRefresh, localChapters) { providerId ->
            preferNative || providerId != nativeSourceId && !(nativeSourceId == "wenku8_library" && providerId == "wenku8")
        }
        val book = selectCandidate(bookTitle, author, active) { CommentMatcher.providerPriority(it, weReadLoggedIn) }
            ?: return null
        if (!enabled() || !autoMatch()) return null
        val binding = CommentSourceBinding(localBookKey, book.providerId, book.providerName, book.bookId, book.title,
            book.author, updatedAtMs = now())
        return resolveSaved(bindings.saveIfAbsent(binding))
    }

    // Previous versions could save a whole discovery set for a comic. Only explicit choices
    // override the native source. An empty manual provider is an explicit unbind.
    private suspend fun comicOverride(key: String): CommentSourceBinding? =
        bindings.get(key)?.takeIf { it.manual || it.disabled }

    private suspend fun resolveComic(
        key: String, title: String, author: String, nativeId: String?, nativeBook: String?, forceRefresh: Boolean,
    ): Resolution? {
        suspend fun manual(binding: CommentSourceBinding): Resolution? {
            if (!binding.disabled && binding.providerId.isBlank()) return null
            val source = if (!binding.disabled && binding.providerId == nativeId && binding.remoteBookId == nativeBook &&
                binding.chapterOffset == 0 && providerEnabled(binding.providerId)) findNative(binding.providerId) else null
            return Resolution(binding, source)
        }
        comicOverride(key)?.let { return manual(it) }
        if (!nativeId.isNullOrBlank() && !nativeBook.isNullOrBlank() && providerEnabled(nativeId)) {
            val source = commentResult("评论来源") { findNative(nativeId) }.getOrNull()
            if (source != null) return Resolution(
                CommentSourceBinding(key, source.id, source.name, nativeBook, title, author), source, defaultNative = true,
            )
        }
        if (!autoMatch() || title.isBlank()) return null
        val candidates = autoMatchCandidates(title, author, forceRefresh) { it in COMIC_AUTO_MATCH_PROVIDERS }
        if (!enabled() || !autoMatch()) return null
        comicOverride(key)?.let { return manual(it) }
        val book = selectCandidate(title, author, candidates) { COMIC_AUTO_MATCH_PROVIDERS.indexOf(it) } ?: return null
        // Keep automatic comic matches transient so native support can be reconsidered on each load.
        return Resolution(CommentSourceBinding(key, book.providerId, book.providerName, book.bookId, book.title,
            book.author, updatedAtMs = now(), scope = commentSourceScope(book.providerId)))
    }

    private fun selectCandidate(
        title: String, author: String, candidates: List<CommentMatcher.BookMatch>, priority: (String) -> Int,
    ): CommentRemoteBook? {
        CommentMatcher.chooseRanked(title, author, candidates, priority)?.let { return it }
        if (CommentMatcher.extractBookMetadata(title, author).author.isBlank()) return null
        // Some review services never publish authors. Only accept unpenalized exact titles here.
        return candidates.filter { it.score >= .89 && it.authorScore == null &&
            CommentMatcher.MatchSignal.TITLE_EXACT in it.signals }.minByOrNull { priority(it.book.providerId) }?.book
    }

    private suspend fun providerMatches(
        provider: NovelCommentProvider, local: CommentMatcher.BookMetadata, queries: List<String>,
        localChapters: List<String>, forceRefresh: Boolean, discovery: Boolean,
    ): List<CommentMatcher.BookMatch> {
        val found = linkedMapOf<String, CommentRemoteBook>()
        var ranked = emptyList<CommentMatcher.BookMatch>()
        for (query in queries) {
            val books = searchRemoteBooks(provider.id, query, forceRefresh).getOrNull().orEmpty()
            for (book in books) found.putIfAbsent(book.bookId, book)
            ranked = CommentMatcher.rankBooks(local, found.values.toList(), discovery).take(5)
            if (ranked.any { it.score >= .72 }) break
        }
        if (localChapters.isEmpty() || provider.id in reviewOnlyCommentProviders) return ranked
        return ranked.mapIndexed { index, match ->
            if (index >= 2 || match.score < .62) return@mapIndexed match
            val chapters = catalogue(provider, match.book.bookId, forceRefresh).getOrNull() ?: return@mapIndexed match
            if (provider.id == "weread" && chapters.size <= 1) return@mapIndexed match
            CommentMatcher.run { match.withCatalogue(localChapters, chapters) }
        }.sortedByDescending { it.score }
    }

    private suspend fun autoMatchCandidates(
        bookTitle: String, author: String, forceRefresh: Boolean = false, localChapters: List<String> = emptyList(),
        include: (String) -> Boolean,
    ): List<CommentMatcher.BookMatch> = coroutineScope {
        val local = CommentMatcher.extractBookMetadata(bookTitle, author)
        val queries = CommentMatcher.searchQueries(bookTitle, author)
        val semaphore = Semaphore(4)
        providerMap.values.filter { it.supportsAutoMatch && available(it) && include(it.id) }
            .map { provider ->
                async(anchorDispatcher) {
                    semaphore.withPermit {
                        withTimeoutOrNull(6_000L) {
                            providerMatches(provider, local, queries, localChapters, forceRefresh, discovery = false)
                        }.orEmpty()
                    }
                }
            }.awaitAll().flatten().filter { providerEnabled(it.book.providerId) }.sortedByDescending { it.score }
    }

    internal suspend fun discoverAll(
        localBookKey: String, bookTitle: String, author: String, isComic: Boolean = false,
        native: CommentSourceBinding? = null, localChapters: List<String> = emptyList(), forceRefresh: Boolean = false,
        expectedSet: CommentBindingSet? = null,
    ): CommentBindingSet = supervisorScope {
        // Compatibility for callers of the old discovery API. Never create an aggregate for a comic.
        if (isComic) {
            val single = comicOverride(localBookKey) ?: native
                ?: resolve(localBookKey, bookTitle, author, null, null, isComic = true, forceRefresh = forceRefresh)?.binding
            return@supervisorScope single?.let(::singleSet)
                ?: CommentBindingSet(localBookKey = localBookKey, mode = CommentBindingMode.SINGLE)
        }
        val persisted = expectedSet ?: bindings.getSet(localBookKey)
        val initial = persisted ?: CommentBindingSet(localBookKey = localBookKey)
        if (initial.sources.any { it.providerId.isBlank() } || !enabled() || !aggregateEnabled() || !autoMatch() ||
            bookTitle.isBlank()) return@supervisorScope initial
        val fresh = now() - initial.discoveredAt
        if (!forceRefresh && initial.discoveredAt != 0L && fresh in 0..DISCOVERY_TTL) return@supervisorScope initial

        val semaphore = Semaphore(4)
        val local = CommentMatcher.extractBookMetadata(bookTitle, author)
        val queries = CommentMatcher.searchQueries(bookTitle, author)
        val authorless = local.author.isBlank()
        suspend fun find(id: String): CommentMatcher.BookMatch? {
            val provider = providerMap[id]?.takeIf { it.supportsAutoMatch && available(it) } ?: return null
            if (id == native?.providerId || id in initial.excludedProviderIds ||
                initial.sources.any { it.providerId == id && (it.manual || it.disabled) }) return null
            return semaphore.withPermit {
                withTimeoutOrNull(4_000L) {
                    val candidates = providerMatches(provider, local, queries, localChapters, forceRefresh, discovery = true)
                    if (authorless && candidates.filter {
                            CommentMatcher.MatchSignal.TITLE_EXACT in it.signals && it.score >= .85
                        }.map { CommentMatcher.normalizeAuthor(it.book.author) }.distinct().size > 1) return@withTimeoutOrNull null
                    candidates.firstOrNull { it.score >= .70 }
                }
            }
        }
        val candidates = NOVEL_DISCOVERY_PROVIDERS.map { id -> async(anchorDispatcher) { find(id) } }
            .awaitAll().filterNotNull()
        discoverySuggestions.put(localBookKey, candidates.filter { it.score < .85 }.map { it.book },
            now() + 30 * 60_000L, 0)
        val confirmed = candidates.filter { it.score >= .85 }
        val loggedIn = isProviderLoggedIn("weread")
        bindings.changeSet(localBookKey) { current ->
            // A clear or a newer discovery may have completed while the searches were running.
            if (current == null && persisted != null || current != null && current.sources.any { it.providerId.isBlank() } ||
                current != null && current.discoveredAt != initial.discoveredAt || !enabled() || !aggregateEnabled() || !autoMatch()) {
                return@changeSet current
            }
            val set = current ?: initial
            val selected = mutableListOf<CommentSourceBinding>()
            val savedSources = set.sources
            val consensusAuthor = if (authorless) {
                val authorEvidence = (savedSources + listOfNotNull(native)).map { it.providerId to it.remoteAuthor } +
                    confirmed.map { it.book.providerId to it.book.author }
                val providerCountsByAuthor = authorEvidence.mapNotNull { (providerId, remoteAuthor) ->
                    CommentMatcher.normalizeAuthor(remoteAuthor).takeIf { it.isNotEmpty() }?.let { it to providerId }
                }.groupBy({ it.first }, { it.second }).mapValues { (_, providers) -> providers.toSet().size }
                providerCountsByAuthor.entries.singleOrNull { (name, count) ->
                    count >= 2 && providerCountsByAuthor.none { (other, otherCount) -> other != name && otherCount >= count }
                }?.key
            } else null
            fun agreesWithConsensus(match: CommentMatcher.BookMatch): Boolean {
                if (consensusAuthor == null) return true
                val remoteAuthor = CommentMatcher.normalizeAuthor(match.book.author)
                return remoteAuthor.isEmpty() || remoteAuthor == consensusAuthor
            }
            val found = confirmed.filter(::agreesWithConsensus).map { (book, score) ->
                CommentSourceBinding(localBookKey, book.providerId, book.providerName, book.bookId, book.title, book.author,
                    updatedAtMs = now(), confidence = score.toFloat(), scope = commentSourceScope(book.providerId))
            }
            val pinned = savedSources.filter { it.manual || it.disabled || set.discoveredAt == 0L }
            val ranked = (savedSources + found).distinctBy { it.providerId }
                .sortedWith(compareBy({ aggregationPriority(it.providerId, loggedIn) }, { it.providerId }))
            val ordered = pinned + listOfNotNull(native) + ranked
            var chapters = 0
            var reviews = 0
            for (source in ordered) {
                if (selected.size >= 4 || source.providerId in set.excludedProviderIds ||
                    selected.any { it.providerId == source.providerId }) continue
                val scope = if (source.providerId in reviewOnlyCommentProviders) SourceScope.BOOK_REVIEW else source.scope
                if (scope == SourceScope.CHAPTER && chapters >= 3 ||
                    scope == SourceScope.BOOK_REVIEW && reviews >= 1) continue
                selected += source.copy(scope = scope)
                if (scope == SourceScope.CHAPTER) chapters++ else reviews++
            }
            val active = set.activeProviderId?.takeIf { id -> selected.any { it.providerId == id } }
                ?: selected.filterNot { it.disabled }.minByOrNull { aggregationPriority(it.providerId, loggedIn) }?.providerId
            set.copy(sources = selected, activeProviderId = active, discoveredAt = now().coerceAtLeast(1))
        } ?: initial
    }

    private suspend fun catalogue(
        provider: NovelCommentProvider, bookId: String, forceRefresh: Boolean,
    ): SourceResult<List<CommentRemoteChapter>> {
        val catalogueKey = providerCacheKey("catalogue", provider.id, bookId)
        return recent(catalogues, catalogueKey, 30 * 60_000L, cache.revision(provider.id), forceRefresh) {
            requireProviderEnabled(provider.id)
            trackedCall(provider.id, forceRefresh) { provider.getChapters(bookId) }
        }
    }

    private suspend fun upgradeGuestWeReadBinding(
        saved: CommentSourceBinding, bookTitle: String, author: String,
    ): CommentSourceBinding? = lock(key("guest-weread", saved.localBookKey)).withLock {
        val current = bindings.get(saved.localBookKey)
        if (current != saved) return@withLock current
        val revision = cache.revision("weread")
        if (guestWeReadChecks.get(saved.localBookKey, now(), revision) == true || isProviderLoggedIn("weread")) {
            return@withLock saved
        }
        val candidates = autoMatchCandidates(bookTitle, author) { it in GUEST_WEREAD_ALTERNATIVES }
        val match = CommentMatcher.chooseRanked(bookTitle, author, candidates, CommentMatcher::providerPriority)
        guestWeReadChecks.put(saved.localBookKey, true, now() + 30 * 60_000L, revision)
        if (match == null || !enabled() || !autoMatch() || !providerEnabled(match.providerId) || isProviderLoggedIn("weread")) {
            return@withLock bindings.get(saved.localBookKey)
        }
        val replacement = CommentSourceBinding(saved.localBookKey, match.providerId, match.providerName, match.bookId,
            match.title, match.author)
        val updated = bindings.replaceIfAuto(saved, replacement)
        if (updated != null && !updated.manual && updated.providerId == replacement.providerId &&
            updated.remoteBookId == replacement.remoteBookId) {
            autoBindingUpgrades.put(saved.localBookKey, AutoBindingUpgrade(saved, updated), now() + 60_000L, 0)
        }
        updated
    }

    private suspend fun findNative(id: String): ComicSource? =
        nativeSource(id)?.takeIf { it.probeNovelComments() }

    private suspend fun providerFor(id: String): NovelCommentProvider? =
        providerMap[id] ?: findNative(id)?.let { source -> ComicSourceCommentProvider(id, source.name) { source } }

    private fun available(provider: NovelCommentProvider): Boolean = provider.available && providerEnabled(provider.id)

    private fun requireProviderEnabled(providerId: String) {
        if (!providerEnabled(providerId)) throw SourceException.ParseError(PROVIDER_DISABLED)
    }

    private suspend fun <T> trackedCall(
        providerId: String, forceRefresh: Boolean = false, fetch: suspend () -> SourceResult<T>,
    ): SourceResult<T> {
        if (!forceRefresh && healthRegistry.isCircuitOpen(providerId)) {
            return SourceResult.Error(SourceException.NetworkError("评论源暂不可用"))
        }
        val result = withContext(networkDispatcher) { commentResult("评论源") { fetch().commentValue() } }
        when (result) {
            is SourceResult.Success -> healthRegistry.recordSuccess(providerId)
            is SourceResult.Error -> {
                val error = result.exception
                if (error is SourceException.NetworkError || error is SourceException.LoginError &&
                    error.kind in UPSTREAM_FAILURES) healthRegistry.recordFailure(providerId)
            }
        }
        return result
    }

    suspend fun searchRemoteBooks(
        providerId: String, query: String, forceRefresh: Boolean = false,
    ): SourceResult<List<CommentRemoteBook>> =
        commentResult("评论源搜索") {
            requireProviderEnabled(providerId)
            val provider = providerMap[providerId] ?: throw SourceException.ParseError("评论源不可用")
            val revision = cache.revision(providerId)
            if (!provider.available) throw SourceException.ParseError("请先配置或启用该评论源")
            val keyword = query.trim().take(150)
            if (keyword.isEmpty()) return@commentResult emptyList()
            val key = key("search", providerId, keyword)
            val books = recent(searches, key, 5 * 60_000L, revision, forceRefresh, searchLocks.getValue(providerId)) {
                requireProviderEnabled(providerId)
                trackedCall(providerId, forceRefresh) { provider.searchBooks(keyword) }
            }.commentValue()
            requireProviderEnabled(providerId)
            books
        }

    suspend fun searchAllNovelProviders(
        query: String, bookTitle: String, author: String, forceRefresh: Boolean = false,
    ): SourceResult<List<CommentMatcher.BookMatch>> = supervisorScope {
        val semaphore = Semaphore(4)
        val results = NOVEL_DISCOVERY_PROVIDERS.mapNotNull { providerMap[it] }
            .filter { it.supportsAutoMatch && available(it) }
            .map { provider ->
                async {
                    semaphore.withPermit {
                        withTimeoutOrNull(6_000L) { searchRemoteBooks(provider.id, query, forceRefresh) }
                            ?: SourceResult.Error(SourceException.NetworkError("评论源搜索超时"))
                    }
                }
            }.awaitAll()
        val successes = results.mapNotNull { it.getOrNull() }
        if (successes.isEmpty()) return@supervisorScope results.filterIsInstance<SourceResult.Error>().firstOrNull()
            ?: SourceResult.Error(SourceException.ParseError("没有可用的小说评论源"))
        val books = successes.flatten().distinctBy { it.providerId to it.bookId }
        withContext(anchorDispatcher) {
            SourceResult.Success(CommentMatcher.rankBooks(bookTitle.ifBlank { query }, author, books))
        }
    }

    suspend fun hasNativeCommentSupport(sourceId: String?): Boolean =
        !sourceId.isNullOrBlank() && commentResult("评论来源") { findNative(sourceId) != null }.getOrNull() == true

    private fun singleSet(binding: CommentSourceBinding) = CommentBindingSet(
        localBookKey = binding.localBookKey, mode = CommentBindingMode.SINGLE,
        activeProviderId = binding.providerId, sources = listOf(binding),
    )

    suspend fun bindSingleSource(binding: CommentSourceBinding): CommentSourceBinding {
        val manual = binding.copy(manual = true, scope = commentSourceScope(binding.providerId), updatedAtMs = now())
        bindings.saveSet(singleSet(manual))
        discoverySuggestions.remove(binding.localBookKey)
        autoBindingUpgrades.remove(binding.localBookKey)
        return manual
    }

    suspend fun resetComicToNativeSource(localBookKey: String) {
        bindings.clear(localBookKey)
        discoverySuggestions.remove(localBookKey)
    }

    suspend fun quickSwitchProvider(
        localBookKey: String, bookTitle: String, author: String, providerId: String,
        isComic: Boolean = false,
    ): SourceResult<CommentSourceBinding?> = commentResult("切换评论源") {
        if (!enabled() || isComic && providerId !in COMIC_AUTO_MATCH_PROVIDERS) return@commentResult null
        val searchTitle = CommentMatcher.cleanSearchTitle(bookTitle)
        val books = searchRemoteBooks(providerId, searchTitle).commentValue()
        val title = CommentMatcher.normalizeBookTitle(bookTitle)
        val match = CommentMatcher.chooseBook(bookTitle, author, books)
            ?: CommentMatcher.rankBooks(bookTitle, author, books).firstOrNull { candidate ->
                candidate.score >= .84 || (title.isNotEmpty() && candidate.book.author.isBlank() &&
                    CommentMatcher.normalizeBookTitle(candidate.book.title) == title)
            }?.book ?: return@commentResult null
        requireProviderEnabled(providerId)
        if (!enabled()) return@commentResult null
        val binding = CommentSourceBinding(localBookKey, providerId, match.providerName, match.bookId, match.title, match.author)
        if (isComic) bindSingleSource(binding) else bindings.saveMatch(binding)
    }

    private suspend fun <T> recent(
        store: RecentValues<SourceResult<T>>, key: String, ttl: Long, revision: Long,
        forceRefresh: Boolean = false, mutex: Mutex = lock(key), fetch: suspend () -> SourceResult<T>,
    ): SourceResult<T> = mutex.withLock {
        if (forceRefresh) store.remove(key)
        store.get(key, now(), revision) ?: commentResult("评论源") { fetch().commentValue() }.also {
            store.put(key, it, now() + if (it is SourceResult.Error) 15_000L else ttl, revision)
        }
    }

    suspend fun invalidateProviderCache(providerId: String) {
        (providerMap[providerId] as? WeReadCommentProvider)?.invalidateCaches()
        (providerMap[providerId] as? QidianCommentProvider)?.invalidateCaches()
        (providerMap[providerId] as? DoubanCommentProvider)?.invalidateCaches()
        invalidateRepositoryCache(providerId)
    }

    suspend fun onProviderToggled(providerId: String) = invalidateRepositoryCache(providerId)

    private suspend fun invalidateRepositoryCache(providerId: String) = cache.invalidateProvider(providerId) {
        val belongs: (String) -> Boolean = { JSONArray(it).optString(1) == providerId }
        searches.removeWhere(belongs)
        catalogues.removeWhere(belongs)
        failures.removeWhere(belongs)
    }

    fun isDiscoveryProvider(providerId: String, isComic: Boolean): Boolean =
        providerId in if (isComic) COMIC_AUTO_MATCH_PROVIDERS else NOVEL_DISCOVERY_PROVIDERS

    fun isAggregationEnabled(): Boolean = aggregateEnabled()
    suspend fun getBindingSet(localBookKey: String) = bindings.getSet(localBookKey)
    suspend fun setBindingMode(localBookKey: String, mode: CommentBindingMode, providerId: String? = null) =
        bindings.setMode(localBookKey, mode, providerId)
    suspend fun addBindingSource(binding: CommentSourceBinding, isComic: Boolean = false): CommentBindingSet? =
        if (isComic) singleSet(bindSingleSource(binding))
        else bindings.upsertSource(binding.copy(manual = true, scope = commentSourceScope(binding.providerId)), maxReviews = 1)
    suspend fun ensureBindingSet(value: CommentBindingSet): CommentBindingSet? =
        bindings.changeSet(value.localBookKey) { it ?: value }
    suspend fun removeBindingSource(localBookKey: String, providerId: String) = bindings.removeSource(localBookKey, providerId)
    suspend fun setBindingSourceDisabled(localBookKey: String, providerId: String, disabled: Boolean) =
        bindings.setSourceDisabled(localBookKey, providerId, disabled)
    suspend fun updateBindingSourceOffset(localBookKey: String, providerId: String, delta: Int) =
        bindings.updateSourceChapterOffset(localBookKey, providerId, delta)

    suspend fun saveBinding(binding: CommentSourceBinding) = bindings.save(binding.copy(manual = true))
    suspend fun clearBinding(localBookKey: String, keepUnmatched: Boolean = false) {
        if (keepUnmatched) bindings.save(CommentSourceBinding(localBookKey, "", "", "", "", manual = true))
        else bindings.clear(localBookKey)
    }
    suspend fun updateChapterOffset(localBookKey: String, delta: Int): CommentSourceBinding? =
        bindings.updateChapterOffset(localBookKey, delta)
    suspend fun setBindingDisabled(localBookKey: String, disabled: Boolean) = bindings.setDisabled(localBookKey, disabled)

    suspend fun loadChapterSummary(
        localBookKey: String, bookTitle: String, author: String, chapterIndex: Int, chapterTitle: String,
        paragraphs: List<String>, nativeSourceId: String? = null, nativeBookId: String? = null,
        nativeChapterId: String? = null, forceRefresh: Boolean = false, isComic: Boolean = false,
        localChapters: List<String> = emptyList(),
        onUpdate: (suspend (ChapterCommentUiBundle) -> Unit)? = null,
    ): ChapterCommentUiBundle {
        if (!isComic && enabled() && aggregateEnabled()) {
            return loadAggregateChapter(ChapterRequest(localBookKey, bookTitle, author, chapterIndex, chapterTitle,
                paragraphs, nativeSourceId, nativeBookId, nativeChapterId, forceRefresh, localChapters), onUpdate)
        }
        val revisions = providerRevisions.value
        val first = loadInitialChapter(localBookKey, bookTitle, author, chapterIndex, chapterTitle, paragraphs,
            nativeSourceId, nativeBookId, nativeChapterId, forceRefresh, isComic, localChapters)
        onUpdate?.invoke(first)
        val summary = first.summary ?: return first
        val provider = providerMap[summary.providerId] ?: return first
        if (summary.paragraphSummaries.isEmpty() || !available(provider) ||
            !forceRefresh && healthRegistry.isCircuitOpen(provider.id)) return first
        val revision = revisions[provider.id] ?: 0L
        if (revision != cache.revision(provider.id)) return first
        val enriched = withContext(Dispatchers.IO) {
            commentResult("章节评论") { enrichBundleSummary(provider, first, summary) }.getOrNull()
        } ?: return first
        if (enriched == summary || !available(provider) || revision != cache.revision(provider.id)) return first
        val sameEdition = summary.providerId == nativeSourceId && summary.remoteBookId == nativeBookId &&
            summary.remoteChapterId == nativeAnchorId(summary.providerId, nativeChapterId)
        val updated = resolveAnchors(first, enriched, paragraphs, sameEdition, chapterTitle)
        if (!(summary.providerId == "weread" && summary.remoteChapterId == WeReadCommentProvider.PUBLIC_CHAPTER_ID)) {
            val cacheKey = summaryKey(summary.providerId, summary.remoteBookId, summary.remoteChapterId)
            lock(cacheKey).withLock {
                val cached = cache.getSummary(cacheKey)
                if (cached == summary) cache.putSummary(cacheKey, enriched, revision)
            }
        }
        if (revision != cache.revision(provider.id)) return first
        onUpdate?.invoke(updated)
        return updated
    }

    private data class ChapterRequest(
        val key: String, val title: String, val author: String, val index: Int, val chapterTitle: String,
        val paragraphs: List<String>, val nativeId: String?, val nativeBook: String?, val nativeChapter: String?,
        val force: Boolean, val localChapters: List<String>,
    )

    private sealed interface ChapterEvent {
        data class Partial(val id: String, val bundle: ChapterCommentUiBundle, val status: ProviderStatus) : ChapterEvent
        data class Discovered(val set: CommentBindingSet?) : ChapterEvent
        data object Finished : ChapterEvent
        data object Flush : ChapterEvent
    }

    private suspend fun loadAggregateChapter(
        request: ChapterRequest, onUpdate: (suspend (ChapterCommentUiBundle) -> Unit)?,
    ): ChapterCommentUiBundle = supervisorScope {
        val saved = bindings.getSet(request.key)
        val native = if (saved == null) withTimeoutOrNull(2_500L) { nativeResolution(request) } else null
        var set = saved ?: CommentBindingSet(localBookKey = request.key, activeProviderId = native?.binding?.providerId,
            sources = listOfNotNull(native?.binding))
        if (set.sources.any { it.providerId.isBlank() }) return@supervisorScope ChapterCommentUiBundle(
            binding = set.primaryBinding(), bindingSet = set,
        ).also { onUpdate?.invoke(it) }

        val events = Channel<ChapterEvent>(Channel.UNLIMITED)
        val partials = linkedMapOf<String, ChapterCommentUiBundle>()
        val statuses = linkedMapOf<String, ProviderStatus>()
        val started = mutableSetOf<String>()
        var pending = 0
        var revision = 0
        var firstSummary = true
        var dirty = false
        var cooling = false
        var flushJob: Job? = null
        var effective = set.effective(true).filter { providerEnabled(it.providerId) }
        fun bundle(): ChapterCommentUiBundle {
            val active = effective.map { it.providerId }.toSet()
            val usable = partials.filterKeys { it in active }
            val merged = CommentAggregator.merge(usable, statuses.filterKeys { it in active }, set, revision)
            val review = effective.firstOrNull { it.scope == SourceScope.BOOK_REVIEW || it.providerId in reviewOnlyCommentProviders }
            val primary = effective.firstOrNull { it.providerId == set.activeProviderId } ?: effective.firstOrNull()
            val single = set.mode == CommentBindingMode.SINGLE
            return merged.copy(
                summary = merged.summary ?: review?.asSummary(),
                binding = primary ?: set.primaryBinding(),
                isAggregated = !single && effective.size > 1,
                notice = if (effective.isEmpty() && set.sources.any { !providerEnabled(it.providerId) }) PROVIDER_DISABLED
                    else merged.notice,
            )
        }
        var last: ChapterCommentUiBundle? = null
        suspend fun emit() {
            dirty = false
            revision++
            val update = withContext(anchorDispatcher) { bundle() }
            last = update
            onUpdate?.invoke(update)
        }
        fun cooldown() {
            flushJob?.cancel()
            cooling = true
            flushJob = launch { delay(120); events.send(ChapterEvent.Flush) }
        }

        suspend fun startSources() {
            effective = set.effective(true).filter { providerEnabled(it.providerId) }
            val fresh = effective.chapterScoped().filter { it.providerId !in started }.take(3 - started.size)
            val jobs = fresh.map { source ->
                val id = source.providerId
                val providerRevision = cache.revision(id)
                started += id
                pending++
                statuses[id] = ProviderStatus.LOADING
                val alias = providerCacheKey("chapter-alias", id, source.remoteBookId, request.key, request.index,
                    request.chapterTitle, source.chapterOffset, request.nativeChapter)
                val cachedId = if (request.force) null else
                    cache.getProviderData(alias)?.takeIf { it.has("chapter") }?.optString("chapter")
                        ?: nativeAnchorId(id, request.nativeChapter).takeIf {
                            matchesNative(source, request) && source.chapterOffset == 0
                        }
                val cached = cachedId?.let { cache.getSummary(summaryKey(id, source.remoteBookId, it)) }
                if (cached != null) partials[id] = resolveAnchors(
                    ChapterCommentUiBundle(binding = source, isNativeSource = matchesNative(source, request)), cached,
                    request.paragraphs, matchesNative(source, request) && source.chapterOffset == 0, request.chapterTitle,
                )
                Triple(source, providerRevision, alias)
            }
            if (jobs.any { it.first.providerId in partials } || jobs.isEmpty() && last == null && effective.isNotEmpty()) {
                if (last == null) emit() else dirty = true
            }
            for ((source, providerRevision, alias) in jobs) launch {
                try {
                    val id = source.providerId
                    val fetch = withTimeoutOrNull(8_000L) {
                        commentResult("章节评论") {
                            val resolved = native?.takeIf { it.binding.providerId == id && it.binding.remoteBookId == source.remoteBookId }
                            val nativeSource = if (matchesNative(source, request) && source.chapterOffset == 0 &&
                                !(id in setOf("qidian", "ihuaben") && providerMap[id] != null)) {
                                resolved?.native ?: findNative(request.nativeId ?: id)
                            } else null
                            loadResolvedChapter(Resolution(source, nativeSource), request.index, request.chapterTitle,
                                request.paragraphs, request.nativeId, request.nativeBook, request.nativeChapter,
                                request.force, false, strictChapter = true)
                        }
                    }
                    val partial = fetch?.getOrNull() ?: ChapterCommentUiBundle(binding = source)
                    val summary = partial.summary
                    val status = when {
                        !providerEnabled(id) || cache.revision(id) != providerRevision -> ProviderStatus.UNAVAILABLE
                        fetch == null -> ProviderStatus.TIMEOUT
                        fetch is SourceResult.Error -> ProviderStatus.FAILED
                        partial.requiresLogin || partial.sessionStale -> ProviderStatus.LOGIN
                        partial.notice == CHAPTER_MISMATCH -> ProviderStatus.CHAPTER_MISMATCH
                        partial.notice == PROVIDER_UNAVAILABLE -> ProviderStatus.UNAVAILABLE
                        partial.notice != null -> ProviderStatus.FAILED
                        summary == null -> ProviderStatus.UNAVAILABLE
                        id == "weread" && !isProviderLoggedIn(id) && summary.paragraphSummaries.any {
                            it.pillKind == PillKind.HIGHLIGHT
                        } -> ProviderStatus.LOGIN
                        summary.chapterCommentCount == 0 && summary.paragraphSummaries.isEmpty() &&
                            summary.quotedComments.isEmpty() && summary.highlights.isEmpty() -> ProviderStatus.EMPTY
                        else -> ProviderStatus.OK
                    }
                    events.send(ChapterEvent.Partial(id, partial, status))
                    if (summary != null) cache.putProviderData(
                        alias, org.json.JSONObject().put("chapter", summary.remoteChapterId), 30 * 60_000L,
                    ) { cache.revision(id) == providerRevision }
                    if (summary == null || summary.paragraphSummaries.isEmpty() || status !in setOf(ProviderStatus.OK, ProviderStatus.LOGIN)) {
                        return@launch
                    }
                    val provider = providerMap[id]?.takeIf(::available) ?: return@launch
                    val enriched = withTimeoutOrNull(8_000L) {
                        withContext(networkDispatcher) {
                            commentResult("章节评论") { enrichBundleSummary(provider, partial, summary) }.getOrNull()
                        }
                    } ?: return@launch
                    if (summary == enriched || cache.revision(id) != providerRevision || !available(provider)) return@launch
                    val updated = resolveAnchors(partial, enriched, request.paragraphs,
                        matchesNative(source, request) && source.chapterOffset == 0, request.chapterTitle)
                    events.send(ChapterEvent.Partial(id, updated, status))
                    if (!(id == "weread" && summary.remoteChapterId == WeReadCommentProvider.PUBLIC_CHAPTER_ID)) {
                        val key = summaryKey(id, summary.remoteBookId, summary.remoteChapterId)
                        lock(key).withLock {
                            if (cache.getSummary(key) == summary) cache.putSummary(key, enriched, providerRevision)
                        }
                    }
                } finally {
                    events.trySend(ChapterEvent.Finished)
                }
            }
        }

        val age = now() - set.discoveredAt
        var discovering = autoMatch() && set.mode == CommentBindingMode.AGGREGATE &&
            set.sources.singleOrNull()?.disabled != true && (set.discoveredAt == 0L || age !in 0..DISCOVERY_TTL)
        if (discovering) launch {
            val updated = commentResult("评论来源") {
                val direct = native ?: withTimeoutOrNull(2_500L) { nativeResolution(request) }
                discoverAll(request.key, request.title, request.author, false, direct?.binding,
                    request.localChapters, expectedSet = saved)
            }.getOrNull()
            events.send(ChapterEvent.Discovered(updated))
        }
        startSources()
        while (pending > 0 || discovering || dirty) {
            when (val event = events.receive()) {
                is ChapterEvent.Partial -> {
                    statuses[event.id] = event.status
                    if (event.status == ProviderStatus.UNAVAILABLE) partials.remove(event.id)
                    else if (event.bundle.summary != null || event.id !in partials) partials[event.id] = event.bundle
                    dirty = true
                    val firstData = firstSummary && event.bundle.summary != null && event.status != ProviderStatus.UNAVAILABLE
                    if (firstData || !cooling) {
                        if (firstData) firstSummary = false
                        emit()
                        cooldown()
                    }
                }
                is ChapterEvent.Discovered -> {
                    discovering = false
                    if (event.set != null && event.set != set) {
                        set = event.set
                        dirty = true
                        startSources()
                        if (dirty && !cooling) { emit(); cooldown() }
                    }
                }
                ChapterEvent.Finished -> pending--
                ChapterEvent.Flush -> {
                    cooling = false
                    if (dirty) { emit(); cooldown() }
                }
            }
        }
        flushJob?.cancel()
        last ?: bundle().also { onUpdate?.invoke(it) }
    }

    private fun CommentSourceBinding.asSummary() =
        ChapterCommentSummary(providerId, providerName, remoteBookId, "")

    private fun matchesNative(source: CommentSourceBinding, request: ChapterRequest): Boolean =
        source.remoteBookId == request.nativeBook && (source.providerId == request.nativeId ||
            source.providerId == "wenku8" && request.nativeId == "wenku8_library")

    private suspend fun nativeResolution(request: ChapterRequest): Resolution? =
        commentResult("评论来源") {
            resolve(request.key, request.title, request.author, request.nativeId, request.nativeBook,
                isComic = false, allowAutoMatch = false)
        }.getOrNull()?.takeIf { it.defaultNative }

    private suspend fun loadInitialChapter(
        localBookKey: String, bookTitle: String, author: String, chapterIndex: Int, chapterTitle: String,
        paragraphs: List<String>, nativeSourceId: String?, nativeBookId: String?, nativeChapterId: String?,
        forceRefresh: Boolean, isComic: Boolean, localChapters: List<String>,
    ): ChapterCommentUiBundle = withContext(Dispatchers.IO) {
        if (!enabled()) return@withContext ChapterCommentUiBundle()
        val resolution = when (val result = commentResult("评论来源") {
            resolve(localBookKey, bookTitle, author, nativeSourceId, nativeBookId, isComic = isComic,
                forceRefresh = forceRefresh, localChapters = localChapters)
        }) {
            is SourceResult.Success -> result.data ?: return@withContext ChapterCommentUiBundle()
            is SourceResult.Error -> return@withContext ChapterCommentUiBundle(notice = result.exception.message)
        }
        suspend fun load(resolved: Resolution): ChapterCommentUiBundle =
            loadResolvedChapter(resolved, chapterIndex, chapterTitle, paragraphs, nativeSourceId, nativeBookId,
                nativeChapterId, forceRefresh, isComic)
        val bundle = load(resolution)
        if (isComic) return@withContext bundle.copy(isComic = true)
        val summary = bundle.summary
        val noComments = summary == null || (summary.chapterCommentCount == 0 && summary.paragraphSummaries.isEmpty() &&
            summary.highlights.isEmpty() && summary.bookReviewCount == 0)
        if (resolution.defaultNative && nativeSourceId in NATIVE_FALLBACK_SOURCES &&
            providerEnabled(resolution.binding.providerId) && autoMatch() && noComments) {
            val fallback = commentResult("评论来源") {
                resolve(localBookKey, bookTitle, author, nativeSourceId, nativeBookId,
                    preferNative = false, forceRefresh = forceRefresh, localChapters = localChapters)
            }.getOrNull()
            if (fallback != null) return@withContext load(fallback)
        }
        bundle
    }

    private fun nativeAnchorId(providerId: String, chapterId: String?): String? =
        chapterId?.takeIf { it.isNotBlank() }?.let {
            if (providerId in setOf("qidian", "ihuaben")) it.substringBefore('?').trimEnd('/')
                .substringAfterLast('/').removeSuffix(".html").takeIf(::isNumericCommentId) ?: it else it
        }

    private suspend fun enrichBundleSummary(
        provider: NovelCommentProvider, bundle: ChapterCommentUiBundle, summary: ChapterCommentSummary,
    ): ChapterCommentSummary {
        if (provider is WeReadCommentProvider && isProviderLoggedIn("weread")) {
            val anchoredUids = bundle.paragraphs.values.flatMap { it.summaries }.mapNotNull {
                it.chapterUid ?: WeReadCommentProvider.bookmarkChapterUid(it.anchorId)
            }.distinct()
            val uids = anchoredUids.ifEmpty {
                listOfNotNull(summary.remoteChapterId.toIntOrNull()?.takeIf { it > 0 })
            }
            val coveredUids = summary.quotedComments.mapNotNull { it.chapterUid }.toSet()
            val needsAttach = summary.remoteChapterId == WeReadCommentProvider.PUBLIC_CHAPTER_ID ||
                (summary.chapterCountPartial && summary.quotedComments.isEmpty()) ||
                anchoredUids.any { it !in coveredUids }
            if (uids.isNotEmpty() && needsAttach) {
                return provider.attachInferredChapterThoughts(summary, uids)
            }
        }
        return provider.enrichSummary(summary)
    }

    private suspend fun resolveAnchors(
        bundle: ChapterCommentUiBundle, summary: ChapterCommentSummary, paragraphs: List<String>,
        sameEdition: Boolean, chapterTitle: String,
    ): ChapterCommentUiBundle = withContext(anchorDispatcher) {
        val context = currentCoroutineContext()
        val anchors = CommentMatcher.anchorParagraphsDetailed(paragraphs, summary, sameEdition, chapterTitle, context::ensureActive)
        // A public snapshot covers the entire book. Only infer chapters if local quotes agree.
        val localSummary = if (summary.providerId == "weread" &&
            summary.remoteChapterId == WeReadCommentProvider.PUBLIC_CHAPTER_ID && isProviderLoggedIn("weread")) {
            val uids = anchors.anchored.values.flatMap { it.summaries }.mapNotNull {
                it.chapterUid ?: WeReadCommentProvider.bookmarkChapterUid(it.anchorId)
            }.distinct()
            if (uids.isEmpty()) summary else {
                val matching = summary.quotedComments.filter { it.chapterUid in uids }
                summary.copy(
                    remoteChapterId = uids.singleOrNull()?.toString() ?: summary.remoteChapterId,
                    quotedComments = matching,
                    chapterCommentCount = if (matching.isNotEmpty()) matching.size else 0,
                    chapterCountPartial = matching.isEmpty() || uids.any { u -> matching.none { it.chapterUid == u } } ||
                        summary.chapterCountPartial,
                )
            }
        } else summary
        bundle.copy(summary = localSummary, paragraphs = anchors.anchored, unanchoredSummaries = anchors.unanchored,
            sessionStale = summary.sessionStale)
    }

    private suspend fun loadResolvedChapter(
        resolution: Resolution, chapterIndex: Int, chapterTitle: String, paragraphs: List<String>,
        nativeSourceId: String?, nativeBookId: String?, nativeChapterId: String?, forceRefresh: Boolean, isComic: Boolean,
        strictChapter: Boolean = false,
    ): ChapterCommentUiBundle {
        val (binding, native) = resolution
        if (binding.disabled) return ChapterCommentUiBundle(binding = binding)
        val revision = cache.revision(binding.providerId)
        val sameEdition = binding.providerId == nativeSourceId && binding.remoteBookId == nativeBookId
        val nativeAnchorId = nativeAnchorId(binding.providerId, nativeChapterId)
            ?: binding.remoteBookId.takeIf { native?.id == "pixiv_novel" }
            ?: "".takeIf { isComic && native != null }
        val directProvider = !isComic && sameEdition && binding.chapterOffset == 0 &&
            binding.providerId in setOf("qidian", "ihuaben") && providerMap[binding.providerId]?.let(::available) == true
        val direct = (native != null || directProvider) && nativeAnchorId != null
        val result = commentResult("章节评论") {
            requireProviderEnabled(binding.providerId)
            val provider = if (direct && native != null && !directProvider) null else providerFor(binding.providerId)
            val source = native?.takeIf { direct && !directProvider } ?: provider?.takeIf { available(it) }
                ?: throw SourceException.ParseError(PROVIDER_UNAVAILABLE)
            if (forceRefresh) (provider as? WeReadCommentProvider)?.invalidateReviewCount(binding.remoteBookId)
            val catalogueKey = providerCacheKey("catalogue", binding.providerId, binding.remoteBookId)
            val chapterId = if (direct) {
                if (forceRefresh) lock(catalogueKey).withLock { catalogues.remove(catalogueKey) }
                checkNotNull(nativeAnchorId)
            } else {
                val chapters = recent(catalogues, catalogueKey, 30 * 60_000L, revision, forceRefresh) {
                    requireProviderEnabled(binding.providerId)
                    trackedCall(binding.providerId, forceRefresh) { checkNotNull(provider).getChapters(binding.remoteBookId) }
                }.commentValue()
                val public = chapters.firstOrNull()?.takeIf {
                    binding.providerId == "weread" && it.chapterId == WeReadCommentProvider.PUBLIC_CHAPTER_ID
                }
                val numbered = if (public == null) chapters else chapters.drop(1)
                val matchedChapter = if (binding.providerId == "weread" && binding.chapterOffset == 0 &&
                    chapterTitle.isNotBlank()) {
                    CommentMatcher.alignChapter(chapterIndex, chapterTitle, numbered, 0,
                        allowPositionFallback = false, rejectMismatch = strictChapter)
                        ?: public
                        ?: CommentRemoteChapter(WeReadCommentProvider.PUBLIC_CHAPTER_ID, "全书热门划线与书评", 0)
                            .takeIf { chapters.size > 1 }
                } else {
                    CommentMatcher.alignChapter(chapterIndex, chapterTitle, numbered, binding.chapterOffset,
                        allowPositionFallback = public == null, rejectMismatch = strictChapter) ?: public
                }
                (matchedChapter ?: chapters.singleOrNull()?.takeIf {
                    !strictChapter || chapterIndex == 0 && binding.chapterOffset == 0
                })?.chapterId ?: throw SourceException.ParseError(CHAPTER_MISMATCH)
            }
            val cacheKey = summaryKey(binding.providerId, binding.remoteBookId, chapterId)
            lock(cacheKey).withLock {
                requireProviderEnabled(binding.providerId)
                if (forceRefresh) {
                    failures.remove(cacheKey)
                    failures.removeWhere { commentPageMatches(it, binding.providerId, binding.remoteBookId, chapterId) }
                    cache.removePages(binding.providerId, binding.remoteBookId, chapterId)
                    (provider as? QidianCommentProvider)?.invalidateSnapshot(binding.remoteBookId)
                }
                val cached = cache.getSummary(cacheKey)
                if (!forceRefresh && cached != null) return@withLock cached
                failures.get(cacheKey, now(), revision)?.let {
                    return@withLock cached?.copy(notice = it.exception.message) ?: it.commentValue()
                }
                when (val fresh = trackedCall(binding.providerId, forceRefresh) {
                    source.getChapterCommentSummary(binding.remoteBookId, chapterId)
                }) {
                    is SourceResult.Success -> fresh.data.copy(
                        providerId = binding.providerId, providerName = binding.providerName,
                        remoteBookId = binding.remoteBookId, remoteChapterId = chapterId,
                    ).also {
                        cache.putSummary(cacheKey, it, revision)
                        failures.remove(cacheKey)
                    }
                    is SourceResult.Error -> {
                        failures.put(cacheKey, fresh, now() + 15_000L, revision)
                        cached?.copy(notice = fresh.exception.message) ?: fresh.commentValue()
                    }
                }
            }
        }
        if (!providerEnabled(binding.providerId)) return ChapterCommentUiBundle(binding = binding, notice = PROVIDER_DISABLED)
        return when (result) {
            is SourceResult.Success -> {
                val summary = result.data
                val nativeAnchor = sameEdition && summary.remoteChapterId == nativeAnchorId
                val bundle = ChapterCommentUiBundle(summary = summary, binding = binding,
                    isNativeSource = native != null || directProvider)
                resolveAnchors(bundle, summary, paragraphs, nativeAnchor, chapterTitle)
            }
            is SourceResult.Error -> ChapterCommentUiBundle(
                binding = binding, isNativeSource = native != null, notice = result.exception.message,
                requiresLogin = result.isCredentialError(),
                sessionStale = binding.providerId == "weread" && weReadProvider?.sessionExpired?.value == true ||
                    result.isCredentialError() && isProviderLoggedIn(binding.providerId),
            )
        }
    }

    /** Local paragraph API. A continuation visits each matched remote paragraph in turn. */
    suspend fun loadParagraphComments(
        bundle: ChapterCommentUiBundle, paragraphIndex: Int, cursor: String? = null, forceRefresh: Boolean = false,
        providerFilter: String? = null, sort: CommentSort = CommentSort.HOT, quoteFilter: String? = null,
    ): SourceResult<NovelCommentPage> = commentResult("段落评论") {
        if (bundle.aggregatePagination() || providerFilter != null) {
            val paragraph = bundle.paragraphs[paragraphIndex] ?: return@commentResult NovelCommentPage(emptyList())
            val refs = paragraphRefs(paragraph, quoteFilter).groupBy { it.providerId }
            val summaries = paragraphSources(bundle, refs.keys)
            return@commentResult commentPages(summaries, providerFilter, cursor, sort) { source, position ->
                val targets = refs.getValue(source.providerId)
                val sourceBundle = paragraphBundle(bundle, source, targets)
                val target = targets.singleOrNull()
                if (source.providerId == "weread" && bundle.providerStatus["weread"] == ProviderStatus.LOGIN) {
                    SourceResult.Error(SourceException.LoginRequired)
                } else if (providerFilter != null && source.providerId != "weread" && target != null &&
                    (target.paragraphIndex != null || target.anchorId != null)) {
                    loadParagraphComments(source.copy(remoteBookId = target.remoteBookId, remoteChapterId = target.remoteChapterId),
                        target.paragraphIndex ?: paragraphIndex, position, target.anchorId, forceRefresh)
                } else loadParagraphComments(sourceBundle, paragraphIndex, position, forceRefresh)
            }
        }
        val summary = (if (bundle.sourceSummaries.isNotEmpty()) bundle.summary else activeSummary(bundle))
            ?: return@commentResult NovelCommentPage(emptyList())
        val resolved = bundle.paragraphs[paragraphIndex] ?: return@commentResult NovelCommentPage(emptyList())
        suspend fun matchingThoughts(items: List<NovelCommentItem>): List<NovelCommentItem> =
            if (items.isEmpty()) emptyList() else withContext(Dispatchers.Default) {
                items.filter { item ->
                    ensureActive()
                    !item.isWeReadHighlight && bestThoughtParagraph(item, bundle.paragraphs) == paragraphIndex
                }
            }
        val thoughts = if (cursor == null && !forceRefresh) matchingThoughts(summary.quotedComments) else emptyList()
        if (summary.providerId == "weread") {
            // WeRead paginates by chapter. Never expose raw chapter rows to a paragraph.
            val uids = resolved.summaries.mapNotNull {
                it.chapterUid ?: WeReadCommentProvider.bookmarkChapterUid(it.anchorId)
            }.distinct().ifEmpty {
                listOfNotNull(summary.remoteChapterId.toIntOrNull()?.takeIf { it > 0 })
            }
            if (uids.size == 1) {
                val uid = uids.single()
                val covered = !forceRefresh && cursor == null && !summary.chapterCountPartial &&
                    summary.quotedComments.any { it.chapterUid == uid } &&
                    (summary.remoteChapterId == uid.toString() || thoughts.isNotEmpty())
                val remote = if (!covered && isProviderLoggedIn("weread")) {
                    loadParagraphComments(summary.copy(remoteChapterId = uid.toString()), 0, cursor,
                        forceRefresh = forceRefresh).commentValue()
                } else null
                val known = if (forceRefresh) emptySet() else summary.quotedComments.mapTo(hashSetOf()) { it.id }
                val fetched = matchingThoughts(remote?.items.orEmpty().filterNot { it.id in known })
                val items = (thoughts + fetched).map { it.withRemoteIds(summary) }
                val next = remote?.nextCursor
                return@commentResult NovelCommentPage(items, next != null, next,
                    totalCount = items.size.takeIf { cursor == null && next == null })
            }
            if (uids.size > 1 && cursor == null && isProviderLoggedIn("weread")) {
                val known = if (forceRefresh) emptySet() else summary.quotedComments.mapTo(hashSetOf()) { it.id }
                val fetchedAll = uids.take(3).flatMap { uid ->
                    val alreadyCovered = !forceRefresh && !summary.chapterCountPartial &&
                        summary.quotedComments.any { it.chapterUid == uid }
                    if (alreadyCovered) emptyList()
                    else loadParagraphComments(summary.copy(remoteChapterId = uid.toString()), 0, null,
                        forceRefresh = forceRefresh).getOrNull()?.items.orEmpty()
                }.distinctBy { it.id }.filterNot { it.id in known }
                val fetched = matchingThoughts(fetchedAll)
                val items = (thoughts + fetched).distinctBy { it.id }.map { it.withRemoteIds(summary) }
                return@commentResult NovelCommentPage(items, false, null, totalCount = items.size)
            }
            val items = thoughts.map { it.withRemoteIds(summary) }
            return@commentResult NovelCommentPage(items, false, null, totalCount = items.size.takeIf { cursor == null })
        }
        val targets = resolved.summaries.filter {
            it.paragraphIndex != null || summary.providerId == "zongheng" && it.anchorId != null
        }.distinctBy { it.paragraphIndex to it.anchorId }
        val quotes = resolved.summaries.mapNotNull { it.quoteText }.toSet()
        val ids = resolved.summaries.mapNotNull { it.anchorId }.toSet()
        val highlights = summary.highlights.filter { it.id in ids || it.quoteText in quotes }
        if (targets.isEmpty()) return@commentResult NovelCommentPage(
            if (cursor == null) (thoughts + highlights).distinctBy { it.id }.map { it.withRemoteIds(summary) } else emptyList(),
            totalCount = resolved.totalCount)
        val position = cursor?.let(::JSONArray)
        val targetIndex = position?.getInt(0) ?: 0
        val target = targets.getOrNull(targetIndex) ?: throw SourceException.ParseError("段评分页游标无效")
        val remoteCursor = position?.takeUnless { it.isNull(1) }?.getString(1)
        val remoteSummary = summary.copy(remoteBookId = target.remoteBookId.ifBlank { summary.remoteBookId },
            remoteChapterId = target.remoteChapterId.ifBlank { summary.remoteChapterId })
        val page = loadParagraphComments(remoteSummary, target.paragraphIndex ?: paragraphIndex, remoteCursor,
            target.anchorId, forceRefresh).commentValue()
        val next = when {
            page.hasMore && page.nextCursor != null -> JSONArray(listOf(targetIndex, page.nextCursor)).toString()
            targetIndex + 1 < targets.size -> JSONArray(listOf(targetIndex + 1, JSONObjectNull)).toString()
            else -> null
        }
        page.copy(items = if (cursor == null) (if (forceRefresh) (page.items + highlights) else (thoughts + page.items + highlights))
            .distinctBy { it.id }.map { it.withRemoteIds(remoteSummary) } else page.items,
            hasMore = next != null, nextCursor = next, totalCount = resolved.totalCount)
    }

    private fun bestThoughtParagraph(
        item: NovelCommentItem, paragraphs: Map<Int, ResolvedParagraphComments>,
    ): Int? {
        val linked = paragraphs.asSequence().filter { (_, paragraph) ->
            paragraph.summaries.any { it.anchorId != null && (item.id == it.anchorId || item.paragraphAnchorId == it.anchorId) }
        }.minOfOrNull { it.key }
        if (linked != null) return linked
        var bestScore = CommentMatcher.QUOTE_MATCH_THRESHOLD
        var best: Int? = null
        for ((index, paragraph) in paragraphs) {
            if (item.chapterUid != null && paragraph.summaries.isNotEmpty() && paragraph.summaries.all {
                    it.chapterUid != null && it.chapterUid != item.chapterUid
                }) continue
            var score = CommentMatcher.quoteScore(item.quoteText, paragraph.localParagraphText)
            for (summary in paragraph.summaries) {
                val uid = summary.chapterUid ?: WeReadCommentProvider.bookmarkChapterUid(summary.anchorId)
                if (item.chapterUid != null && uid != null && uid != item.chapterUid) continue
                val sameChapter = item.chapterUid != null && item.chapterUid == uid
                score = maxOf(score, CommentMatcher.quoteScore(item.quoteText, summary.quoteText,
                    item.quoteRange, summary.quoteRange, sameChapter))
                for (quote in summary.quotes) {
                    if (quote.text != summary.quoteText) score = maxOf(score, CommentMatcher.quoteScore(item.quoteText, quote.text))
                }
            }
            if (score > bestScore || score == bestScore && (best == null || index < best)) {
                bestScore = score
                best = index
            }
        }
        return best
    }

    /** Remote indices and cursors are used verbatim for direct source calls. */
    suspend fun loadParagraphComments(
        summary: ChapterCommentSummary, paragraphIndex: Int, cursor: String? = null, anchorId: String? = null,
        forceRefresh: Boolean = false,
    ): SourceResult<NovelCommentPage> = loadPage(summary, "paragraph", cursor, paragraphIndex, anchorId, forceRefresh) { source ->
        source.getParagraphComments(summary.remoteBookId, summary.remoteChapterId, paragraphIndex, anchorId, cursor).map { page ->
            if (anchorId == null || summary.providerId == "weread") page else page.copy(items = page.items.map { item ->
                if (item.paragraphAnchorId == null) item.copy(paragraphAnchorId = anchorId) else item
            })
        }
    }

    internal suspend fun loadUnanchoredParagraphComments(
        bundle: ChapterCommentUiBundle, paragraph: ParagraphCommentSummary, cursor: String?, forceRefresh: Boolean,
    ): SourceResult<NovelCommentPage> = commentResult("段落评论") {
        val summary = bundle.sourceSummaries[paragraph.providerId] ?: activeSummary(bundle)
            ?: return@commentResult NovelCommentPage(emptyList())
        loadParagraphComments(summary, paragraph.paragraphIndex ?: 0, cursor, paragraph.anchorId, forceRefresh).commentValue()
    }

    suspend fun loadChapterComments(
        summary: ChapterCommentSummary, cursor: String? = null, forceRefresh: Boolean = false,
    ): SourceResult<NovelCommentPage> = loadPage(summary, "chapter", cursor, forceRefresh = forceRefresh) {
        it.getChapterComments(summary.remoteBookId, summary.remoteChapterId, cursor)
    }

    suspend fun loadBookReviews(
        summary: ChapterCommentSummary, cursor: String? = null, forceRefresh: Boolean = false,
    ): SourceResult<NovelCommentPage> = loadPage(summary, "book", cursor, forceRefresh = forceRefresh) {
        it.getBookReviews(summary.remoteBookId, cursor)
    }

    private fun ChapterCommentUiBundle.aggregatePagination() =
        isAggregated || aggregateEnabled() && bindingSet?.mode == CommentBindingMode.AGGREGATE

    internal fun paragraphRefs(paragraph: ResolvedParagraphComments, quote: String?): List<ProviderParagraphRef> {
        if (quote == null) return paragraph.refs
        fun matches(text: String?) = CommentMatcher.quoteScore(quote, text) >= CommentMatcher.QUOTE_MATCH_THRESHOLD
        val focusedSpans = paragraph.spans.filter { matches(it.quoteText) }
        val counts = paragraph.refs.groupingBy { it.providerId }.eachCount()
        return paragraph.refs.filter { ref ->
            matches(ref.quoteText) || paragraph.summaries.any {
                it.providerId == ref.providerId && it.anchorId == ref.anchorId && it.paragraphIndex == ref.paragraphIndex &&
                    it.quotes.any { snippet -> matches(snippet.text) }
            } || focusedSpans.any { span ->
                ref.providerId in span.providerIds && (counts[ref.providerId] == 1 ||
                    ref.anchorId != null && span.key.startsWith(ref.providerId + ":" + ref.anchorId + ":"))
            }
        }
    }

    private fun paragraphSources(bundle: ChapterCommentUiBundle, ids: Set<String>): List<ChapterCommentSummary> =
        (bundle.sourceSummaries.values.ifEmpty { listOfNotNull(bundle.summary) }).filter { it.providerId in ids }

    private fun paragraphBundle(
        bundle: ChapterCommentUiBundle, summary: ChapterCommentSummary, refs: List<ProviderParagraphRef>,
    ): ChapterCommentUiBundle {
        val providerId = summary.providerId
        val relevant = refs.map { it.anchorId to it.paragraphIndex }.toSet()
        val paragraphs = bundle.paragraphs.mapValues { (_, paragraph) ->
            // Match thoughts against all competing anchors from the same provider.
            val matching = paragraph.summaries.filter { it.providerId == providerId &&
                (providerId == "weread" || (it.anchorId to it.paragraphIndex) in relevant) }
            paragraph.copy(summaries = matching, totalCount = matching.sumOf { it.count.coerceAtLeast(0) })
        }
        return ChapterCommentUiBundle(summary = summary, paragraphs = paragraphs,
            sourceSummaries = mapOf(providerId to summary))
    }

    private suspend fun commentPages(
        summaries: List<ChapterCommentSummary>, providerFilter: String?, cursor: String?, sort: CommentSort,
        fetch: suspend (ChapterCommentSummary, String?) -> SourceResult<NovelCommentPage>,
    ): NovelCommentPage {
        if (!enabled()) return NovelCommentPage(emptyList())
        val sources = summaries.filter { providerEnabled(it.providerId) }.associateBy { it.providerId }
        if (providerFilter != null) return sources[providerFilter]?.let { fetch(it, cursor).commentValue() }
            ?: NovelCommentPage(emptyList())
        if (sources.isEmpty()) return NovelCommentPage(emptyList())
        return withContext(anchorDispatcher) {
            CommentAggregator.page(sources.keys, cursor, sort, now()) { id, position ->
                fetch(sources.getValue(id), position)
            }
        }
    }

    private suspend fun loadWeReadChapterComments(
        bundle: ChapterCommentUiBundle, summary: ChapterCommentSummary, cursor: String?, forceRefresh: Boolean,
    ): SourceResult<NovelCommentPage> {
        if (summary.providerId != "weread" || summary.remoteChapterId != WeReadCommentProvider.PUBLIC_CHAPTER_ID) {
            return loadChapterComments(summary, cursor, forceRefresh)
        }
        if (cursor != null) return SourceResult.Success(NovelCommentPage(emptyList()))
        if (!forceRefresh && summary.quotedComments.isNotEmpty() && !summary.chapterCountPartial) {
            val total = summary.chapterCommentCount.takeIf { it > 0 } ?: summary.quotedComments.size
            return SourceResult.Success(NovelCommentPage(summary.quotedComments.map { it.withRemoteIds(summary) },
                totalCount = total))
        }
        val uids = bundle.paragraphs.values.flatMap { it.summaries }.mapNotNull {
            it.chapterUid ?: WeReadCommentProvider.bookmarkChapterUid(it.anchorId)
        }.distinct().take(10)
        if (uids.isEmpty() || !isProviderLoggedIn("weread")) {
            return SourceResult.Success(NovelCommentPage(emptyList()))
        }
        val pages = uids.map { uid ->
            loadChapterComments(summary.copy(remoteChapterId = uid.toString()), null, forceRefresh)
        }
        val succeeded = pages.mapNotNull { it.getOrNull() }
        if (succeeded.isEmpty()) {
            return pages.filterIsInstance<SourceResult.Error>().firstOrNull()
                ?: SourceResult.Success(NovelCommentPage(emptyList()))
        }
        val items = succeeded.flatMap { it.items }.distinctBy { it.id }
        val total = maxOf(items.size, succeeded.sumOf { it.totalCount ?: it.items.size })
        return SourceResult.Success(NovelCommentPage(items, false, null, total))
    }

    suspend fun loadChapterComments(
        bundle: ChapterCommentUiBundle, cursor: String? = null, forceRefresh: Boolean = false,
        providerFilter: String? = null, sort: CommentSort = CommentSort.HOT,
    ): SourceResult<NovelCommentPage> = commentResult("章节评论") {
        if (bundle.aggregatePagination() || providerFilter != null) {
            commentPages(bundle.sourceSummaries.values.ifEmpty { listOfNotNull(bundle.summary) }.filter {
                providerFilter != null || it.providerId !in chapterCommentUnsupportedProviders || it.chapterCommentCount > 0
            }.toList(), providerFilter, cursor, sort) { summary, position ->
                loadWeReadChapterComments(bundle, summary, position, forceRefresh)
            }
        } else {
            (if (bundle.bindingSet != null) bundle.summary else activeSummary(bundle))
                ?.takeUnless { bundle.bindingSet != null && it.providerId in reviewOnlyCommentProviders }
                ?.let { loadWeReadChapterComments(bundle, it, cursor, forceRefresh).commentValue() }
                ?: NovelCommentPage(emptyList())
        }
    }

    suspend fun loadBookReviews(
        bundle: ChapterCommentUiBundle, cursor: String? = null, forceRefresh: Boolean = false,
        providerFilter: String? = null, sort: CommentSort = CommentSort.HOT,
    ): SourceResult<NovelCommentPage> = commentResult("书评") {
        if (bundle.aggregatePagination() || providerFilter != null) {
            val sources = bundle.bindingSet?.effective(true)?.filter { providerEnabled(it.providerId) }?.reviewScoped()
                ?.map { bundle.sourceSummaries[it.providerId] ?: it.asSummary() }
                ?: bundle.sourceSummaries.values.ifEmpty { listOfNotNull(bundle.summary) }.toList()
            commentPages(sources, providerFilter, cursor, sort) { summary, position ->
                loadBookReviews(summary, position, forceRefresh)
            }
        } else {
            (if (bundle.bindingSet != null) bundle.summary else activeSummary(bundle))
                ?.let { loadBookReviews(it, cursor, forceRefresh).commentValue() } ?: NovelCommentPage(emptyList())
        }
    }

    suspend fun loadCommentReplies(
        bundle: ChapterCommentUiBundle, item: NovelCommentItem, cursor: String? = null,
    ): SourceResult<NovelCommentReplyPage> = commentResult("回复") {
        val summary = bundle.sourceSummaries[item.providerId] ?: bundle.summary?.takeIf { it.providerId == item.providerId }
        val bookId = item.remoteBookId.ifBlank { summary?.remoteBookId.orEmpty() }
        val chapterId = item.remoteChapterId.ifBlank { item.chapterUid?.toString() ?: summary?.remoteChapterId.orEmpty() }
        val source = providerMap[item.providerId] ?: findNative(item.providerId)
            ?: return@commentResult NovelCommentReplyPage(emptyList(), status = ProviderStatus.UNAVAILABLE)
        if (bookId.isBlank()) return@commentResult NovelCommentReplyPage(emptyList(), status = ProviderStatus.UNAVAILABLE)
        val page = trackedCall(item.providerId) {
            source.getCommentReplies(bookId, chapterId, item.id, item.paragraphAnchorId, cursor)
        }.commentValue()
        page.copy(nextCursor = page.nextCursor?.takeIf { it.isNotBlank() && it != cursor })
    }

    suspend fun loadCommentReplies(
        bundle: ChapterCommentUiBundle, commentId: String, cursor: String? = null, paragraphAnchorId: String? = null,
    ): SourceResult<NovelCommentReplyPage> = commentResult("楼中楼回复") {
        val summary = activeSummary(bundle) ?: return@commentResult NovelCommentReplyPage(emptyList())
        val native = if (bundle.isNativeSource) findNative(summary.providerId) else null
        val provider = if (native == null) providerFor(summary.providerId)?.takeIf { available(it) } else null
        val source = native ?: provider ?: throw SourceException.ParseError(PROVIDER_UNAVAILABLE)
        val page = trackedCall(summary.providerId) {
            source.getCommentReplies(summary.remoteBookId, summary.remoteChapterId, commentId, paragraphAnchorId, cursor)
        }.commentValue()
        requireProviderEnabled(summary.providerId)
        page.copy(nextCursor = page.nextCursor?.takeIf { it.isNotBlank() && it != cursor })
    }

    private suspend fun activeSummary(bundle: ChapterCommentUiBundle): ChapterCommentSummary? {
        if (!enabled() || bundle.binding?.disabled == true) return null
        bundle.summary?.let { requireProviderEnabled(it.providerId) }
        val binding = bundle.binding ?: return bundle.summary
        val current = if (bundle.isComic) comicOverride(binding.localBookKey) else bindings.get(binding.localBookKey)
        if (current != null && (current.disabled || current.providerId != binding.providerId ||
                current.remoteBookId != binding.remoteBookId || current.chapterOffset != binding.chapterOffset)) return null
        return bundle.summary
    }

    private suspend fun loadPage(
        summary: ChapterCommentSummary, kind: String, cursor: String?, paragraphIndex: Int? = null, anchorId: String? = null,
        forceRefresh: Boolean = false,
        fetch: suspend (NovelCommentCapable) -> SourceResult<NovelCommentPage>,
    ): SourceResult<NovelCommentPage> = commentResult("评论列表") {
        if (!enabled()) return@commentResult NovelCommentPage(emptyList())
        requireProviderEnabled(summary.providerId)
        val revision = cache.revision(summary.providerId)
        val provider = providerMap[summary.providerId]
        if (provider != null && !available(provider)) throw SourceException.ParseError(PROVIDER_UNAVAILABLE)
        val native = findNative(summary.providerId)
        val source = if (kind == "book" || summary.providerId in setOf("qidian", "ihuaben")) provider ?: native else native ?: provider
        if (source == null) throw SourceException.ParseError(PROVIDER_UNAVAILABLE)
        val key = providerCacheKey(kind, summary.providerId, summary.remoteBookId,
            summary.remoteChapterId.takeUnless { kind == "book" }, paragraphIndex, anchorId, cursor)
        val page = lock(key).withLock {
            requireProviderEnabled(summary.providerId)
            if (forceRefresh) {
                failures.remove(key)
                cache.removePage(key)
            }
            cache.getPage(key, summary.providerId)?.let { return@withLock it }
            failures.get(key, now(), revision)?.let { return@withLock it.commentValue() }
            when (val result = trackedCall(summary.providerId, forceRefresh) { fetch(source) }) {
                is SourceResult.Success -> {
                    val page = result.data
                    val validCursor = page.nextCursor?.takeIf { page.hasMore && it.isNotBlank() && it != cursor }
                    page.copy(hasMore = validCursor != null, nextCursor = validCursor,
                        items = page.items.map { it.withRemoteIds(summary, anchorId) }).also {
                        cache.putPage(key, it) { revision == cache.revision(summary.providerId) }
                    }
                }
                is SourceResult.Error -> {
                    failures.put(key, result, now() + 15_000L, revision)
                    result.commentValue()
                }
            }
        }
        requireProviderEnabled(summary.providerId)
        page.copy(items = page.items.map { it.withRemoteIds(summary, anchorId) })
    }

    private fun NovelCommentItem.withRemoteIds(summary: ChapterCommentSummary, anchor: String? = null) = copy(
        providerId = summary.providerId,
        remoteBookId = remoteBookId.ifBlank { summary.remoteBookId },
        remoteChapterId = remoteChapterId.ifBlank { chapterUid?.toString() ?: summary.remoteChapterId },
        paragraphAnchorId = paragraphAnchorId ?: anchor.takeUnless { summary.providerId == "weread" },
    )

    private suspend fun summaryKey(providerId: String, bookId: String, chapterId: String): String =
        providerCacheKey("summary", providerId, bookId, chapterId)

    private suspend fun providerCacheKey(kind: String, providerId: String, bookId: String, vararg parts: Any?): String {
        val scope = weReadCacheScope(providerId)?.let { "v2:$it" }
        return if (scope == null) key(kind, providerId, bookId, *parts) else key(kind, providerId, bookId, *parts, scope)
    }

    private suspend fun weReadCacheScope(providerId: String): String? = when {
        providerId != "weread" -> null
        weReadProvider?.sessionExpired?.value == true -> "expired"
        isProviderLoggedIn(providerId) -> "web"
        else -> "public"
    }

    companion object {
        private const val DISCOVERY_TTL = 7 * 24 * 60 * 60_000L
        private const val CHAPTER_MISMATCH = "评论源目录中未匹配到这一章"
        private val NOVEL_DISCOVERY_PROVIDERS = listOf("qidian", "zongheng", "jjwxc", "ihuaben", "weread", "17k", "wenku8", "douban")
        private val GUEST_WEREAD_ALTERNATIVES = setOf("qidian", "jjwxc", "zongheng", "ihuaben")
        val COMIC_AUTO_MATCH_PROVIDERS = setOf("bangumi", "tencentcomic", "douban", "anilist", "kitsu")
        private val UPSTREAM_FAILURES = setOf(SourceException.LoginFailureKind.RATE_LIMITED,
            SourceException.LoginFailureKind.SERVER_ERROR, SourceException.LoginFailureKind.NO_REACHABLE_NODE,
            SourceException.LoginFailureKind.NETWORK)
        private const val PROVIDER_UNAVAILABLE = "绑定的评论源当前不可用"
        private const val PROVIDER_DISABLED = "该评论源已在设置中关闭"
        private val NATIVE_FALLBACK_SOURCES = setOf("fanqie", "sfacg", "qidian", "ihuaben", "wenku8_library")
        private val JSONObjectNull = org.json.JSONObject.NULL
        private fun key(vararg parts: Any?): String = JSONArray(parts.toList()).toString()

        fun create(context: Context, sourceManager: SourceManager): NovelCommentRepository {
            val app = context.applicationContext
            val preferences = com.example.data.PreferencesManager(app)
            val secrets = CommentSecretStore(app)
            val cache = CommentCacheStore(File(app.cacheDir, "novel_comments.json"))
            val providerCache = CommentCacheStore(File(app.cacheDir, "novel_comment_providers.json"))
            return NovelCommentRepository(
                CommentBindingStore(File(app.filesDir, "novel_comment_bindings.json")),
                cache,
                listOf(
                    WeReadCommentProvider(secrets, providerCache),
                    DoubanCommentProvider { secrets.readCookies("douban") },
                    QidianCommentProvider({ secrets.readCookies("qidian") }, providerCache),
                    JjwxcCommentProvider(),
                    ZonghengCommentProvider(),
                    K17CommentProvider(),
                    Wenku8CommentProvider(providerCache),
                    IhuabenCommentProvider(),
                    BangumiCommentProvider(),
                    TencentComicCommentProvider(),
                    AniListCommentProvider(),
                    KitsuCommentProvider(),
                ),
                { sourceManager.getSource(it) as? ComicSource },
                { preferences.novelCommentsEnabled }, { preferences.autoMatchCommentsForLocalBooks },
                providerEnabled = preferences::isCommentProviderEnabled,
                secretStore = secrets,
                aggregateEnabled = { preferences.commentAggregateEnabled },
            )
        }
    }
}

private class ComicSourceCommentProvider(
    override val id: String,
    override val name: String,
    private val source: suspend () -> ComicSource,
) : NovelCommentProvider {
    override suspend fun searchBooks(keyword: String) = source().search(keyword).map { results ->
        results.map { CommentRemoteBook(id, name, it.comicId ?: it.id, it.title, it.author, it.cover, it.description.orEmpty()) }
    }

    override suspend fun getChapters(bookId: String) = source().getChapters(bookId).map { chapters ->
        chapters.mapIndexed { index, chapter -> CommentRemoteChapter(chapter.id, chapter.title, index) }
    }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) =
        source().getChapterCommentSummary(bookId, chapterId)

    override suspend fun getParagraphComments(bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?) =
        source().getParagraphComments(bookId, chapterId, paragraphIndex, anchorId, cursor)

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) =
        source().getChapterComments(bookId, chapterId, cursor)

    override suspend fun getBookReviews(bookId: String, cursor: String?) = source().getBookReviews(bookId, cursor)

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ) = source().getCommentReplies(bookId, chapterId, commentId, paragraphAnchorId, cursor)
}
