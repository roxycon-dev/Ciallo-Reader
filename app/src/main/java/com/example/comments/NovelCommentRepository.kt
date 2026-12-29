package com.example.comments

import android.content.Context
import com.example.source.ComicSource
import com.example.source.SourceException
import com.example.source.SourceManager
import com.example.source.SourceResult
import kotlinx.coroutines.Dispatchers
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
) {
    private val providerMap = providers.associateBy { it.id }
    val providerDescriptors: List<CommentProviderDescriptor> = providerMap.values.filter { it.supportsAutoMatch }.map {
        CommentProviderDescriptor(it.id, it.name)
    }
    fun providerDescriptors(isComic: Boolean = false): List<CommentProviderDescriptor> =
        if (isComic) providerDescriptors.sortedBy { it.id !in COMIC_AUTO_MATCH_PROVIDERS } else providerDescriptors

    fun isProviderEnabled(providerId: String): Boolean = providerEnabled(providerId)
    suspend fun isProviderLoggedIn(providerId: String): Boolean = secretStore?.hasCookies(providerId) == true
    private val searchLocks = providerMap.mapValues { Mutex() }
    internal val providerRevisions = cache.providerRevisions
    internal val weReadProvider get() = providerMap["weread"] as? WeReadCommentProvider
    private val locks = Array(32) { Mutex() }
    private fun lock(key: String) = locks[(key.hashCode() and Int.MAX_VALUE) % locks.size]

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
        @Synchronized fun remove(key: String) { entries.remove(key) }
        @Synchronized fun removeWhere(predicate: (String) -> Boolean) { entries.keys.removeAll(predicate) }
    }

    private val searches = RecentValues<SourceResult<List<CommentRemoteBook>>>()
    private val catalogues = RecentValues<SourceResult<List<CommentRemoteChapter>>>()
    private val failures = RecentValues<SourceResult.Error>()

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
        preferNative: Boolean = true, isComic: Boolean = false,
    ): Resolution? {
        if (!enabled()) return null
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
        bindings.get(localBookKey)?.let { return resolveSaved(it) }
        if (preferNative && !nativeSourceId.isNullOrBlank() && !nativeBookId.isNullOrBlank()) {
            val directProvider = if (isComic) null else when (nativeSourceId) {
                "qidian", "ihuaben" -> providerMap[nativeSourceId]
                "wenku8_library" -> providerMap["wenku8"]
                else -> null
            }
            if (directProvider != null && available(directProvider) && isNumericCommentId(nativeBookId)) {
                return Resolution(CommentSourceBinding(localBookKey, directProvider.id, directProvider.name,
                    nativeBookId, bookTitle, author), defaultNative = true)
            }
            if (!isComic && !providerEnabled(nativeSourceId)) {
                val name = providerMap[nativeSourceId]?.name ?: nativeSource(nativeSourceId)?.name ?: nativeSourceId
                return Resolution(CommentSourceBinding(localBookKey, nativeSourceId, name, nativeBookId, bookTitle, author))
            }
            val source = if (!providerEnabled(nativeSourceId)) null else if (isComic) {
                commentResult("评论来源") { findNative(nativeSourceId) }.getOrNull()
            } else findNative(nativeSourceId)
            if (source != null) return Resolution(
                CommentSourceBinding(localBookKey, source.id, source.name, nativeBookId, bookTitle, author), source,
                defaultNative = true,
            )
        }
        if (!autoMatch() || bookTitle.isBlank()) return null
        val searchTitle = CommentMatcher.cleanSearchTitle(bookTitle)
        val candidates = coroutineScope {
            providerMap.values.filter { it.supportsAutoMatch && available(it) &&
                (!isComic || it.id in COMIC_AUTO_MATCH_PROVIDERS) &&
                (preferNative || it.id != nativeSourceId && !(nativeSourceId == "wenku8_library" && it.id == "wenku8"))
            }.map { provider ->
                async {
                    withTimeoutOrNull(6_000L) { searchRemoteBooks(provider.id, searchTitle).getOrNull() }.orEmpty()
                }
            }.awaitAll().flatten()
        }
        val active = candidates.filter { providerEnabled(it.providerId) }
        val book = CommentMatcher.chooseBook(bookTitle, author, active) ?: run {
            // Bangumi's authorless exact matches are ordered by collection count.
            val title = CommentMatcher.normalizeBookTitle(bookTitle)
            active.firstOrNull { title.isNotEmpty() && it.providerId == "bangumi" && it.author.isBlank() &&
                CommentMatcher.normalizeBookTitle(it.title) == title }
        } ?: return null
        if (!enabled() || !autoMatch()) return null
        val binding = CommentSourceBinding(localBookKey, book.providerId, book.providerName, book.bookId, book.title,
            book.author, updatedAtMs = now())
        // Reconsider the native comic source on the next load and respect any explicit match made during the search.
        if (isComic) return resolveSaved(bindings.get(localBookKey) ?: binding)
        return resolveSaved(bindings.saveIfAbsent(binding))
    }

    private suspend fun findNative(id: String): ComicSource? =
        nativeSource(id)?.takeIf { it.probeNovelComments() }

    private suspend fun providerFor(id: String): NovelCommentProvider? =
        providerMap[id] ?: findNative(id)?.let { source -> ComicSourceCommentProvider(id, source.name) { source } }

    private fun available(provider: NovelCommentProvider): Boolean = provider.available && providerEnabled(provider.id)

    private fun requireProviderEnabled(providerId: String) {
        if (!providerEnabled(providerId)) throw SourceException.ParseError(PROVIDER_DISABLED)
    }

    suspend fun searchRemoteBooks(providerId: String, query: String): SourceResult<List<CommentRemoteBook>> =
        commentResult("评论源搜索") {
            requireProviderEnabled(providerId)
            val provider = providerMap[providerId] ?: throw SourceException.ParseError("评论源不可用")
            val revision = cache.revision(providerId)
            if (!provider.available) throw SourceException.ParseError("请先配置或启用该评论源")
            val keyword = query.trim().take(150)
            if (keyword.isEmpty()) return@commentResult emptyList()
            val key = key("search", providerId, keyword)
            val books = recent(searches, key, 5 * 60_000L, revision, mutex = searchLocks.getValue(providerId)) {
                requireProviderEnabled(providerId)
                provider.searchBooks(keyword)
            }.commentValue()
            requireProviderEnabled(providerId)
            books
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
        bindings.saveMatch(CommentSourceBinding(localBookKey, providerId, match.providerName, match.bookId,
            match.title, match.author))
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

    suspend fun saveBinding(binding: CommentSourceBinding) = bindings.save(binding)
    suspend fun clearBinding(localBookKey: String, keepUnmatched: Boolean = false) {
        if (keepUnmatched) bindings.save(CommentSourceBinding(localBookKey, "", "", "", ""))
        else bindings.clear(localBookKey)
    }
    suspend fun updateChapterOffset(localBookKey: String, delta: Int): CommentSourceBinding? =
        bindings.updateChapterOffset(localBookKey, delta)
    suspend fun setBindingDisabled(localBookKey: String, disabled: Boolean) = bindings.setDisabled(localBookKey, disabled)

    suspend fun loadChapterSummary(
        localBookKey: String, bookTitle: String, author: String, chapterIndex: Int, chapterTitle: String,
        paragraphs: List<String>, nativeSourceId: String? = null, nativeBookId: String? = null,
        nativeChapterId: String? = null, forceRefresh: Boolean = false, isComic: Boolean = false,
    ): ChapterCommentUiBundle = withContext(Dispatchers.IO) {
        if (!enabled()) return@withContext ChapterCommentUiBundle()
        val resolution = when (val result = commentResult("评论来源") {
            resolve(localBookKey, bookTitle, author, nativeSourceId, nativeBookId, isComic = isComic)
        }) {
            is SourceResult.Success -> result.data ?: return@withContext ChapterCommentUiBundle()
            is SourceResult.Error -> return@withContext ChapterCommentUiBundle(notice = result.exception.message)
        }
        suspend fun load(resolved: Resolution): ChapterCommentUiBundle =
            loadResolvedChapter(resolved, chapterIndex, chapterTitle, paragraphs, nativeSourceId, nativeBookId,
                nativeChapterId, forceRefresh, isComic)
        val bundle = load(resolution)
        val summary = bundle.summary
        val noComments = summary == null || (summary.chapterCommentCount == 0 && summary.paragraphSummaries.isEmpty() &&
            summary.highlights.isEmpty() && summary.bookReviewCount == 0)
        if (resolution.defaultNative && (isComic || nativeSourceId in NATIVE_FALLBACK_SOURCES) &&
            providerEnabled(resolution.binding.providerId) && autoMatch() && noComments) {
            val fallback = commentResult("评论来源") {
                resolve(localBookKey, bookTitle, author, nativeSourceId, nativeBookId, preferNative = false, isComic = isComic)
            }.getOrNull()
            if (fallback != null) return@withContext load(fallback)
        }
        bundle
    }

    private suspend fun loadResolvedChapter(
        resolution: Resolution, chapterIndex: Int, chapterTitle: String, paragraphs: List<String>,
        nativeSourceId: String?, nativeBookId: String?, nativeChapterId: String?, forceRefresh: Boolean, isComic: Boolean,
    ): ChapterCommentUiBundle {
        val (binding, native) = resolution
        if (binding.disabled) return ChapterCommentUiBundle(binding = binding)
        val revision = cache.revision(binding.providerId)
        val sameEdition = binding.providerId == nativeSourceId && binding.remoteBookId == nativeBookId
        val nativeAnchorId = nativeChapterId?.takeIf { it.isNotBlank() }?.let {
            if (binding.providerId == "qidian") it.substringAfterLast('/').takeIf(::isNumericCommentId) else it
        }
            ?: binding.remoteBookId.takeIf { native?.id == "pixiv_novel" }
            ?: "".takeIf { isComic && native != null }
        val directQidian = sameEdition && binding.chapterOffset == 0 &&
            binding.providerId == "qidian" && providerMap["qidian"] != null
        val direct = (native != null || directQidian) && nativeAnchorId != null
        val result = commentResult("章节评论") {
            requireProviderEnabled(binding.providerId)
            val provider = if (direct && native != null && !directQidian) null else providerFor(binding.providerId)
            val source = native?.takeIf { direct && !directQidian } ?: provider?.takeIf { available(it) }
                ?: throw SourceException.ParseError("绑定的评论源当前不可用")
            if (forceRefresh) (provider as? WeReadCommentProvider)?.invalidateReviewCount(binding.remoteBookId)
            val catalogueKey = key("catalogue", binding.providerId, binding.remoteBookId)
            val chapterId = if (direct) {
                if (forceRefresh) lock(catalogueKey).withLock { catalogues.remove(catalogueKey) }
                checkNotNull(nativeAnchorId)
            } else {
                val chapters = recent(catalogues, catalogueKey, 30 * 60_000L, revision, forceRefresh) {
                    requireProviderEnabled(binding.providerId)
                    checkNotNull(provider).getChapters(binding.remoteBookId)
                }.commentValue()
                val public = chapters.firstOrNull()?.takeIf {
                    binding.providerId == "weread" && it.chapterId == WeReadCommentProvider.PUBLIC_CHAPTER_ID
                }
                val numbered = if (public == null) chapters else chapters.drop(1)
                (CommentMatcher.alignChapter(chapterIndex, chapterTitle, numbered, binding.chapterOffset,
                    allowPositionFallback = public == null) ?: public ?: chapters.singleOrNull())?.chapterId
                    ?: throw SourceException.ParseError("评论源目录中未匹配到这一章")
            }
            val cacheKey = key("summary", binding.providerId, binding.remoteBookId, chapterId)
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
                when (val fresh = commentResult("章节评论") {
                    source.getChapterCommentSummary(binding.remoteBookId, chapterId).commentValue()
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
                val anchors = withContext(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    CommentMatcher.anchorParagraphs(paragraphs, summary, nativeAnchor, chapterTitle, context::ensureActive)
                }
                ChapterCommentUiBundle(summary, anchors, binding, native != null || directQidian)
            }
            is SourceResult.Error -> ChapterCommentUiBundle(
                binding = binding, isNativeSource = native != null, notice = result.exception.message,
                requiresLogin = result.exception is SourceException.LoginError || result.exception == SourceException.LoginRequired,
            )
        }
    }

    /** Local paragraph API. A continuation visits each matched remote paragraph in turn. */
    suspend fun loadParagraphComments(
        bundle: ChapterCommentUiBundle, paragraphIndex: Int, cursor: String? = null, forceRefresh: Boolean = false,
    ): SourceResult<NovelCommentPage> = commentResult("段落评论") {
        val summary = activeSummary(bundle) ?: return@commentResult NovelCommentPage(emptyList())
        val resolved = bundle.paragraphs[paragraphIndex] ?: return@commentResult NovelCommentPage(emptyList())
        val targets = resolved.summaries.filter { it.paragraphIndex != null }.distinctBy { it.paragraphIndex to it.anchorId }
        val quotes = resolved.summaries.mapNotNull { it.quoteText }.toSet()
        val ids = resolved.summaries.mapNotNull { it.anchorId }.toSet()
        val thoughts = summary.quotedComments.filter { it.id in ids || it.quoteText in quotes }
        val highlights = summary.highlights.filter { it.id in ids || it.quoteText in quotes }
        if (targets.isEmpty()) return@commentResult NovelCommentPage(
            if (cursor == null) (thoughts + highlights).distinctBy { it.id } else emptyList(),
            totalCount = resolved.totalCount)
        val position = cursor?.let(::JSONArray)
        val targetIndex = position?.getInt(0) ?: 0
        val target = targets.getOrNull(targetIndex) ?: throw SourceException.ParseError("段评分页游标无效")
        val remoteCursor = position?.takeUnless { it.isNull(1) }?.getString(1)
        val page = loadParagraphComments(summary, checkNotNull(target.paragraphIndex), remoteCursor,
            target.anchorId, forceRefresh).commentValue()
        val next = when {
            page.hasMore && page.nextCursor != null -> JSONArray(listOf(targetIndex, page.nextCursor)).toString()
            targetIndex + 1 < targets.size -> JSONArray(listOf(targetIndex + 1, JSONObjectNull)).toString()
            else -> null
        }
        page.copy(items = if (cursor == null) (thoughts + page.items + highlights).distinctBy { it.id } else page.items,
            hasMore = next != null, nextCursor = next, totalCount = resolved.totalCount)
    }

    /** Remote indices and cursors are used verbatim for direct source calls. */
    suspend fun loadParagraphComments(
        summary: ChapterCommentSummary, paragraphIndex: Int, cursor: String? = null, anchorId: String? = null,
        forceRefresh: Boolean = false,
    ): SourceResult<NovelCommentPage> = loadPage(summary, "paragraph", cursor, paragraphIndex, anchorId, forceRefresh) { source ->
        source.getParagraphComments(summary.remoteBookId, summary.remoteChapterId, paragraphIndex, anchorId, cursor).map { page ->
            if (anchorId == null) page else page.copy(items = page.items.map { item ->
                if (item.paragraphAnchorId == null) item.copy(paragraphAnchorId = anchorId) else item
            })
        }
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

    suspend fun loadChapterComments(
        bundle: ChapterCommentUiBundle, cursor: String? = null, forceRefresh: Boolean = false,
    ): SourceResult<NovelCommentPage> =
        commentResult("章节评论") {
            activeSummary(bundle)?.let { loadChapterComments(it, cursor, forceRefresh).commentValue() } ?: NovelCommentPage(emptyList())
        }

    suspend fun loadBookReviews(
        bundle: ChapterCommentUiBundle, cursor: String? = null, forceRefresh: Boolean = false,
    ): SourceResult<NovelCommentPage> =
        commentResult("书评") {
            activeSummary(bundle)?.let { loadBookReviews(it, cursor, forceRefresh).commentValue() } ?: NovelCommentPage(emptyList())
        }

    suspend fun loadCommentReplies(
        bundle: ChapterCommentUiBundle, commentId: String, cursor: String? = null, paragraphAnchorId: String? = null,
    ): SourceResult<NovelCommentReplyPage> = commentResult("楼中楼回复") {
        val summary = activeSummary(bundle) ?: return@commentResult NovelCommentReplyPage(emptyList())
        val native = if (bundle.isNativeSource) findNative(summary.providerId) else null
        val provider = if (native == null) providerFor(summary.providerId)?.takeIf { available(it) } else null
        val source = native ?: provider ?: throw SourceException.ParseError("绑定的评论源当前不可用")
        val page = source.getCommentReplies(
            summary.remoteBookId, summary.remoteChapterId, commentId, paragraphAnchorId, cursor,
        ).commentValue()
        requireProviderEnabled(summary.providerId)
        page.copy(nextCursor = page.nextCursor?.takeIf { it.isNotBlank() && it != cursor })
    }

    private suspend fun activeSummary(bundle: ChapterCommentUiBundle): ChapterCommentSummary? {
        if (!enabled() || bundle.binding?.disabled == true) return null
        bundle.summary?.let { requireProviderEnabled(it.providerId) }
        val binding = bundle.binding ?: return bundle.summary
        val current = bindings.get(binding.localBookKey)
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
        if (provider != null && !available(provider)) throw SourceException.ParseError("绑定的评论源当前不可用")
        val native = findNative(summary.providerId)
        val source = if (kind == "book" || summary.providerId == "qidian") provider ?: native else native ?: provider
        if (source == null) throw SourceException.ParseError("绑定的评论源当前不可用")
        val key = key(kind, summary.providerId, summary.remoteBookId,
            summary.remoteChapterId.takeUnless { kind == "book" }, paragraphIndex, anchorId, cursor)
        val page = lock(key).withLock {
            requireProviderEnabled(summary.providerId)
            if (forceRefresh) {
                failures.remove(key)
                cache.removePage(key)
            }
            cache.getPage(key, summary.providerId)?.let { return@withLock it }
            failures.get(key, now(), revision)?.let { return@withLock it.commentValue() }
            when (val result = commentResult("评论列表") { fetch(source).commentValue() }) {
                is SourceResult.Success -> {
                    val page = result.data
                    val validCursor = page.nextCursor?.takeIf { page.hasMore && it.isNotBlank() && it != cursor }
                    page.copy(hasMore = validCursor != null, nextCursor = validCursor).also {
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
        page
    }

    companion object {
        val COMIC_AUTO_MATCH_PROVIDERS = setOf("bangumi", "douban", "tencentcomic", "anilist", "kitsu")
        private const val PROVIDER_DISABLED = "该评论源已在设置中关闭"
        private val NATIVE_FALLBACK_SOURCES = setOf("fanqie", "sfacg", "qidian", "ihuaben", "wenku8_library")
        private val JSONObjectNull = org.json.JSONObject.NULL
        private fun key(vararg parts: Any?): String = JSONArray(parts.toList()).toString()

        fun create(context: Context, sourceManager: SourceManager): NovelCommentRepository {
            val app = context.applicationContext
            val preferences = com.example.data.PreferencesManager(app)
            val secrets = CommentSecretStore(app)
            return NovelCommentRepository(
                CommentBindingStore(File(app.filesDir, "novel_comment_bindings.json")),
                CommentCacheStore(File(app.cacheDir, "novel_comments.json")),
                listOf(
                    WeReadCommentProvider(secrets),
                    DoubanCommentProvider { secrets.readCookies("douban") },
                    QidianCommentProvider { secrets.readCookies("qidian") },
                    JjwxcCommentProvider(),
                    ZonghengCommentProvider(),
                    K17CommentProvider(),
                    Wenku8CommentProvider(),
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
