package com.example.data.favorite

import com.example.data.ContentMutationGate
import com.example.data.CustomCoverFiles
import com.example.data.CategoryDenied
import com.example.data.sameFavoriteMembership
import com.example.data.validatedCover
import com.example.i18n.tr
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.withLock

import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.SearchBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/** 距上次检查超过这个间隔才在「进入栏 / 下拉刷新」时联网检查更新。 */
const val UPDATE_CHECK_INTERVAL_MS = 30 * 60 * 1000L

/** 「全部」是筛选伪分类，不是真实分类行（不写进 favorite_categories）。 */
const val ALL_FAV_CATEGORY_NAME = "全部"

/**
 * 「我喜欢的」+ 阅读进度的仓库：收藏、进度、下载三态互不耦合的唯一出口。
 *
 * 设计要点：
 * - 收藏/进度用 (sourceId, comicId) 关联，与 Book（本地下载）完全独立：
 *   取消喜欢不动下载与进度，删除下载也不动喜欢与进度；
 * - 更新检查带两级限流（全局并发 ≤3 + 同一来源每秒最多 1 个请求），
 *   单本失败只标记该本、不影响其他本，避免被来源封禁。
 */
class FavoriteRepository(
    private val dao: FavoriteDao,
    private val comicSourceOf: suspend (String) -> ComicSource?,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val repoScope = scope
    internal var categoryStore: com.example.data.CategoryStore? = null
    @Volatile var catalogContext: android.content.Context? = null
    private val catalogMutex = kotlinx.coroutines.sync.Mutex()

    /* ───────────── 收藏 ───────────── */

    val favorites: StateFlow<List<FavoriteEntity>> = dao.allFavorites()
        .map { rows -> validated(rows) }
        .flowOn(Dispatchers.IO)
        .stateIn(repoScope, SharingStarted.Eagerly, emptyList())

    /** 收藏主键集合（书架卡片右下角小心形用；Room Flow 全量订阅，不做 N 次单查） */
    val favoriteKeys: StateFlow<Set<String>> = dao.favoriteKeys()
        .map { it.toSet() }
        .stateIn(repoScope, SharingStarted.Eagerly, emptySet())

    /* ───────────── 收藏分类（独立于书架） ───────────── */

    /** 「我喜欢的」自己的分类体系；书架的 categories 与本表互不干涉。 */
    val favoriteCategories: StateFlow<List<FavoriteCategoryEntity>> =
        dao.favoriteCategories().stateIn(repoScope, SharingStarted.Eagerly, emptyList())

    suspend fun addFavoriteCategory(name: String) {
        if (name.isBlank() || name.trim() in setOf(ALL_FAV_CATEGORY_NAME, FAV_DEFAULT_CATEGORY, "未分类")) return
        dao.insertFavoriteCategory(
            FavoriteCategoryEntity(
                name = name.trim(),
                sortOrder = dao.favoriteCategoriesSync().size,
            )
        )
    }

    suspend fun renameFavoriteCategory(oldName: String, newName: String) {
        if (newName.isBlank() || oldName == newName) return
        if (oldName == FAV_DEFAULT_CATEGORY || newName.trim() in setOf(FAV_DEFAULT_CATEGORY, ALL_FAV_CATEGORY_NAME, "未分类")) return
        dao.renameFavoriteCategoryCascade(oldName, newName.trim())
    }

    /** 删除分类：里面的收藏退回「默认」，绝不连带删除收藏本身。 */
    suspend fun deleteFavoriteCategory(name: String) {
        if (name == FAV_DEFAULT_CATEGORY) return
        dao.deleteFavoriteCategoryAndRetag(name, FAV_DEFAULT_CATEGORY)
    }

    /** 保证分类存在（收藏/拖拽落点前调用，避免出现"有收藏但没有分类行"）。 */
    suspend fun ensureFavoriteCategory(name: String) {
        if (name.isBlank() || name == ALL_FAV_CATEGORY_NAME) return
        if (dao.favoriteCategoriesSync().none { it.name == name }) {
            dao.insertFavoriteCategory(
                FavoriteCategoryEntity(name = name, sortOrder = dao.favoriteCategoriesSync().size)
            )
        }
    }

    suspend fun isFavorite(sourceId: String, comicId: String): Boolean =
        dao.favorite(sourceId, comicId) != null

    private fun validated(rows: List<FavoriteEntity>): List<FavoriteEntity> {
        val root = catalogContext?.filesDir ?: return rows
        return rows.map { it.validatedCover(root) }
    }

    suspend fun favoritesSnapshot(): List<FavoriteEntity> = withContext(Dispatchers.IO) {
        validated(dao.allFavoritesSync())
    }

    suspend fun replaceFavorite(
        from: ComicKey,
        book: SearchBook,
        newChapters: List<ComicChapter>,
    ): FavoriteMigrationReport = withContext(Dispatchers.IO) {
        require(from.valid && book.sourceId.isNotBlank() && book.id.isNotBlank())
        require(from.raw != favoriteKey(book.sourceId, book.id))
        require(newChapters.isNotEmpty()) { tr("新来源暂无可用章节，暂时无法迁移") }
        catalogMutex.lock()
        try {
            val catalog = catalogContext?.let(::ChapterCatalog)
            var oldChapters = catalog?.read(from.sourceId, from.comicId).orEmpty()
            if (oldChapters.isEmpty()) {
                val source = comicSourceOf(from.sourceId)
                val loaded = try {
                    kotlinx.coroutines.withTimeoutOrNull(15_000) { source?.getChapters(from.comicId) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) { null }
                if (loaded is com.example.source.SourceResult.Success) oldChapters = loaded.data
            }
            val mapping = ComicChapterMatching.mapping(oldChapters, newChapters).mapValues { it.value.id }
            val ordered = ComicReadingLogic.ordered(newChapters)
            val latest = ordered.lastOrNull()?.chapter
            val replacement = FavoriteEntity(
                sourceId = book.sourceId, comicId = book.id,
                title = book.title, author = book.author, coverUrl = book.cover,
                serialStatus = serialStatusOf(book.comicInfo?.status),
                latestChapterId = latest?.id, latestChapterTitle = latest?.title,
                lastCheckedAt = System.currentTimeMillis(),
            )
            // Write catalog first: a failed disk write must not remove the old favorite.
            catalog?.write(book.sourceId, book.id, newChapters)
            val commit = suspend {
                dao.replaceFavoriteMapped(from, replacement, mapping,
                    ordered.associate { it.chapter.id to it.order }, latest?.id)
            }
            categoryStore?.favoriteWrite(listOf(from.sourceId to from.comicId, book.sourceId to book.id), commit)
                ?: commit()
        } finally { catalogMutex.unlock() }
    }

    fun favoriteFlow(sourceId: String, comicId: String): Flow<FavoriteEntity?> =
        dao.favoriteFlow(sourceId, comicId)
            .map { row -> catalogContext?.let { row?.validatedCover(it.filesDir) } ?: row }
            .flowOn(Dispatchers.IO)

    /** A refresh changes metadata only. An explicit set is used only on the first insert. */
    suspend fun add(
        book: SearchBook,
        category: String = FAV_DEFAULT_CATEGORY,
        chapters: List<ComicChapter> = emptyList(),
        firstGroups: Set<Int>? = null,
    ) {
        if (book.sourceId.isBlank() || book.id.isBlank()) return
        val store = categoryStore
        if (store == null) addChecked(book, category, chapters, firstGroups)
        else store.favoriteWrite(listOf(book.sourceId to book.id)) { addChecked(book, category, chapters, firstGroups) }
    }

    private suspend fun addChecked(
        book: SearchBook, category: String, chapters: List<ComicChapter>, firstGroups: Set<Int>?,
    ) {
        val top = ComicReadingLogic.ordered(chapters).lastOrNull()
        val existing = dao.favorite(book.sourceId, book.id)
        val groups = if (existing != null || firstGroups == null) null else {
            dao.favoriteCategoriesSync().filterTo(linkedSetOf()) {
                it.id in firstGroups && it.name != FAV_DEFAULT_CATEGORY
            }.also { if (it.size != firstGroups.size) throw com.example.data.CategoryDenied() }
        }
        val useCategory = existing?.categoryName ?: groups?.minByOrNull { it.id }?.name
            ?: if (groups != null || category == ALL_FAV_CATEGORY_NAME) FAV_DEFAULT_CATEGORY else category
        if (groups == null) ensureFavoriteCategory(useCategory)
        dao.addOrRefresh(
            (existing ?: FavoriteEntity(
                sourceId = book.sourceId,
                comicId = book.id,
                title = book.title,
                author = book.author,
                coverUrl = book.cover,
            )).copy(
                title = book.title,
                author = book.author,
                coverUrl = book.cover ?: existing?.coverUrl,
                categoryName = useCategory,
                categoryMemberships = groups ?: existing?.categoryMemberships,
                sourceAlive = true,
                serialStatus = book.comicInfo?.status?.let(::serialStatusOf) ?: existing?.serialStatus ?: SerialStatus.UNKNOWN.code,
                latestChapterId = top?.chapter?.id ?: existing?.latestChapterId,
                latestChapterTitle = top?.chapter?.title ?: existing?.latestChapterTitle,
            )
        )
    }

    /** 批量加入收藏：返回成功条数（无来源的书由调用方提前过滤）。 */
    suspend fun addAll(books: List<SearchBook>, category: String = FAV_DEFAULT_CATEGORY): Int {
        val valid = books.filter { it.sourceId.isNotBlank() && it.id.isNotBlank() }
        valid.forEach { add(it, category) }
        return valid.size
    }

    private suspend fun retireRemovedCovers(paths: Set<String>) {
        val root = catalogContext?.filesDir ?: return
        if (paths.isEmpty()) return
        // Reacquire only AFTER the transaction has committed; another edit or
        // restore may already have acquired a reference in the meantime.
        ContentMutationGate.mutex.withLock {
            paths.forEach { CustomCoverFiles.deleteUnused(root, it, dao::referencesCustomCover) }
        }
    }

    suspend fun remove(sourceId: String, comicId: String): Unit = withContext(Dispatchers.IO) {
        val store = categoryStore
        val commit = suspend {
            val path = dao.favorite(sourceId, comicId)?.customCoverPath
            dao.deleteFavorite(sourceId, comicId)
            setOfNotNull(path)
        }
        val removed = if (store == null) ContentMutationGate.mutex.withLock { commit() }
            else store.favoriteWrite(listOf(sourceId to comicId), commit)
        retireRemovedCovers(removed)
    }

    suspend fun removeByKeys(keys: List<String>): Unit = withContext(Dispatchers.IO) {
        if (keys.isEmpty()) return@withContext
        val store = categoryStore
        val targets = keys.toSet()
        // The old UI key is not injective. Never split it or use it directly as
        // a DELETE predicate. Resolve exactly one pair per key, then verify again
        // under the write gate before deleting anything.
        suspend fun resolve(): List<FavoriteEntity> {
            val grouped = dao.allFavoritesSync().groupBy { favoriteKey(it.sourceId, it.comicId) }
            return targets.mapNotNull { key ->
                val matches = grouped[key] ?: return@mapNotNull null
                matches.singleOrNull() ?: throw CategoryDenied()
            }
        }
        val selected = resolve()
        if (selected.isEmpty()) return@withContext
        val commit = suspend {
            val rows = resolve()
            if (rows.size != selected.size || rows.indices.any { !rows[it].sameFavoriteMembership(selected[it]) })
                throw CategoryDenied()
            rows.forEach { dao.deleteFavorite(it.sourceId, it.comicId) }
            rows.mapNotNullTo(mutableSetOf()) { it.customCoverPath }
        }
        val removed = if (store == null) ContentMutationGate.mutex.withLock { commit() }
            else store.favoriteWrite(selected.map { it.sourceId to it.comicId }, commit)
        retireRemovedCovers(removed)
    }

    suspend fun moveToCategory(keys: List<String>, category: String) {
        ensureFavoriteCategory(category)
        dao.moveFavoritesToCategory(keys, category)
    }

    /* ───────────── 阅读进度（与收藏、下载无关） ───────────── */

    /** 全部漫画级进度，按 "sourceId::comicId" 索引（聚合列表用，避免 N 次单查）。 */
    val progressByKey: StateFlow<Map<String, ComicProgressEntity>> = dao.allProgress()
        .map { list -> list.associateBy { favoriteKey(it.sourceId, it.comicId) } }
        .stateIn(repoScope, SharingStarted.Eagerly, emptyMap())

    fun progressFlow(sourceId: String, comicId: String): Flow<ComicProgressEntity?> =
        dao.progressFlow(sourceId, comicId)

    fun chapterStatesFlow(sourceId: String, comicId: String): Flow<List<ChapterReadEntity>> =
        dao.chapterStates(sourceId, comicId)

    suspend fun chapterStates(sourceId: String, comicId: String): Map<String, ChapterReadEntity> =
        dao.chapterStatesSync(sourceId, comicId).associateBy { it.chapterId }

    /**
     * 翻页时保存进度（调用方做防抖；退出阅读器/进后台强制调用一次）。
     * 同时维护章节级状态：未读完 → 阅读中，读完（最后一页 或 ≥90%）→ 已读。
     */
    suspend fun saveProgress(
        sourceId: String,
        comicId: String,
        chapterId: String,
        chapterIndex: Int,
        pageIndex: Int,
        pageCount: Int,
        hasUnreadPortion: Boolean = false,
    ) {
        val finished = !hasUnreadPortion && ComicReadingLogic.isFinished(pageIndex, pageCount)
        dao.upsertProgress(
            ComicProgressEntity(
                sourceId = sourceId,
                comicId = comicId,
                lastChapterId = chapterId,
                lastChapterIndex = chapterIndex,
                lastPageIndex = pageIndex.coerceAtLeast(0),
                lastPageCount = pageCount.coerceAtLeast(0),
                lastReadAt = System.currentTimeMillis(),
            )
        )
        dao.editChapterState(sourceId, comicId, chapterId, chapterIndex) {
            it.copy(
                status = if (finished) ChapterReadState.READ.code else ChapterReadState.READING.code,
                pageIndex = pageIndex.coerceAtLeast(0),
                pageCount = pageCount.coerceAtLeast(0),
                chapterIndex = chapterIndex,
            )
        }
    }

    /** 手动把某一章标记为已读/未读（长按章节）。 */
    suspend fun markChapter(
        sourceId: String,
        comicId: String,
        chapterId: String,
        chapterIndex: Int,
        read: Boolean,
    ) {
        dao.editChapterState(sourceId, comicId, chapterId, chapterIndex) {
            it.copy(status = if (read) ChapterReadState.READ.code else ChapterReadState.UNREAD.code,
                chapterIndex = chapterIndex)
        }
    }

    /** 详情页左滑/右滑该话卡片：切换书签标注。 */
    suspend fun setChapterBookmark(
        sourceId: String,
        comicId: String,
        chapterId: String,
        chapterIndex: Int,
        bookmarked: Boolean,
        rawOffset: Int? = null,
    ) {
        if (rawOffset != null && rawOffset < 0) return
        dao.editChapterState(sourceId, comicId, chapterId, chapterIndex) { previous ->
            if (rawOffset == null) {
                // Explicit whole-chapter toggle in the catalogue (also used for comics).
                previous.copy(bookmarked = bookmarked, novelPageOffsets = previous.novelPageOffsets.takeIf { bookmarked })
            } else {
                val other = previous.novelBookmarks().filterNot { it == rawOffset }
                val anchors = if (bookmarked) listOf(rawOffset) + other else other
                previous.copy(bookmarked = anchors.isNotEmpty(), novelPageOffsets =
                    anchors.takeIf { it.isNotEmpty() }?.joinToString(","))
            }
        }
    }

    /** 「将以上全部标记为已读」（按阅读序号批量置位）。 */
    suspend fun markChaptersReadUpTo(sourceId: String, comicId: String, maxIndex: Int) =
        dao.markChaptersReadUpTo(sourceId, comicId, maxIndex)

    /** 进入章节列表时记录「已见」快照，用于之后显示「新」小红点。 */
    suspend fun markSeen(sourceId: String, comicId: String, chapters: List<ComicChapter>) {
        reconcileCatalog(sourceId,comicId,chapters)
        val seq = ComicReadingLogic.ordered(chapters)
        val top = seq.lastOrNull()?.chapter?.id
        val cur = dao.progress(sourceId, comicId)
        dao.upsertProgress(
            (cur ?: ComicProgressEntity(sourceId = sourceId, comicId = comicId)).copy(
                seenTopChapterId = top ?: cur?.seenTopChapterId,
                seenChapterCount = seq.size,
            )
        )
    }

    /** 换源迁移（粗糙版）：收藏 + 进度 + 章节状态整体搬到新的 (sourceId, comicId)。 */
    suspend fun migrateKey(from: ComicKey, to: ComicKey) =
        dao.migrateKey(from.sourceId, from.comicId, to.sourceId, to.comicId)

    /**
     * 换源迁移（推荐）：按「阅读序号」把章节状态映射到新源的章节上。
     *
     * 不同书源的 chapterId 毫无关系，直接整体搬（[migrateKey]）会让已读状态全部错位；
     * 这里用归一化后的阅读序号做映射：旧源第 N 话的已读状态 → 新源第 N 话。
     * 差集（新源多出/缺失的章节）保持未读，不做猜测。
     *
     * @param newChapters 新源的章节列表（用于建立序号 → 新 chapterId 的映射）
     * @return 成功映射的章节条数
     */
    suspend fun migrateByOrder(
        from: ComicKey,
        to: ComicKey,
        newChapters: List<ComicChapter>,
    ): Int = withContext(Dispatchers.IO) {
        if (!from.valid || !to.valid || from.raw == to.raw) return@withContext 0
        val seq = ComicReadingLogic.ordered(newChapters)
        val oldStates = dao.chapterStatesSync(from.sourceId, from.comicId)
        val oldProg = dao.progress(from.sourceId, from.comicId)
        val oldFav = dao.favorite(from.sourceId, from.comicId)

        val catalog=catalogContext?.let { ChapterCatalog(it) }
        val identities=catalog?.mapping(catalog.read(from.sourceId,from.comicId),newChapters).orEmpty()
        val orders=seq.associate { it.chapter.id to it.order }
        val mapped=oldStates.mapNotNull { state -> identities[state.chapterId]?.let { chapter ->
            state.copy(sourceId=to.sourceId,comicId=to.comicId,chapterId=chapter.id,chapterIndex=orders[chapter.id] ?: -1)
        } }
        val progressChapter=oldProg?.lastChapterId?.let { identities[it] }
        val newProgress=if(oldProg!=null && progressChapter!=null) oldProg.copy(sourceId=to.sourceId,comicId=to.comicId,
            lastChapterId=progressChapter.id,lastChapterIndex=orders[progressChapter.id] ?: -1,
            seenTopChapterId=seq.lastOrNull()?.chapter?.id,seenChapterCount=seq.size) else null
        val complete=mapped.size==oldStates.size && (oldProg?.lastChapterId==null || progressChapter!=null)
        dao.migrateResolved(from,to,mapped,newProgress,oldFav?.copy(sourceId=to.sourceId,comicId=to.comicId),complete)
        catalog?.write(to.sourceId,to.comicId,newChapters)
        mapped.size
    }

    private suspend fun reconcileCatalog(source:String,comic:String,chapters:List<ComicChapter>) = withContext(Dispatchers.IO) {
        val context=catalogContext ?: return@withContext
        catalogMutex.lock()
        try {
            val catalog=ChapterCatalog(context)
            val oldChapters=catalog.read(source,comic)
            val mapping=catalog.mapping(oldChapters,chapters)
            val orders=ComicReadingLogic.ordered(chapters).associate { it.chapter.id to it.order }
            val states=dao.chapterStatesSync(source,comic)
            val byId=chapters.associateBy { it.id }
            val knownIds=oldChapters.mapTo(HashSet()) { it.id }
            fun resolved(id:String)=mapping[id] ?: byId[id]?.takeIf { id !in knownIds }
            // Reindex even unchanged IDs after normalizing a previously descending catalogue.
            val changed=states.mapNotNull { state -> resolved(state.chapterId)?.let { chapter ->
                state.copy(chapterId=chapter.id,chapterIndex=orders[chapter.id] ?: state.chapterIndex)
                    .takeIf { it != state }
            } }
            val progress=dao.progress(source,comic)
            val mapped=progress?.lastChapterId?.let(::resolved)
            val updated=if(mapped!=null) progress?.copy(lastChapterId=mapped.id,lastChapterIndex=orders[mapped.id] ?: progress.lastChapterIndex) else null
            val changedIds=changed.mapTo(HashSet()) { it.chapterId }
            val oldIds=states.filter { state -> mapping[state.chapterId]?.let { it.id != state.chapterId && it.id in changedIds } == true }.map { it.chapterId }
            dao.reconcileChapterIds(source,comic,changed,updated,oldIds)
            catalog.write(source,comic,chapters)
        } finally { catalogMutex.unlock() }
    }

    /* ───────────── 更新检测 ───────────── */

    private val updateGate = Semaphore(3)
    private val lastRequestAt = ConcurrentHashMap<String, Long>()
    private var checking = false

    /** 单本失败不影响其他本；并发 ≤3，同一来源每秒最多 1 个请求。 */
    private suspend fun throttle(sourceId: String) {
        val last = lastRequestAt[sourceId] ?: 0L
        val wait = (last + 1000L) - System.currentTimeMillis()
        if (wait > 0) delay(min(wait, 1000L))
        lastRequestAt[sourceId] = System.currentTimeMillis()
    }

    /** Do not hold a database transaction or the mutation gate across network IO. */
    private suspend fun refreshIfVisible(
        target: FavoriteEntity, action: suspend (FavoriteEntity) -> Unit = {},
    ): Boolean {
        val store = categoryStore
        val check = suspend {
            val live = dao.favorite(target.sourceId, target.comicId)
            if (live == null || !live.sameFavoriteMembership(target)) false
            else {
                action(live)
                true
            }
        }
        return if (store == null) check() else try {
            store.favoriteWrite(listOf(target.sourceId to target.comicId), check)
        } catch (_: CategoryDenied) {
            false
        }
    }

    /** Revalidate after queueing, source resolution, and again on response.
     * Only the exact, still-visible favorite may receive a health or chapter update. */
    private suspend fun refreshFavorite(fav: FavoriteEntity, recordFailures: Boolean): Boolean {
        var resolvedSource: ComicSource? = null
        try {
            throttle(fav.sourceId)
            if (!refreshIfVisible(fav)) return false
            val source = comicSourceOf(fav.sourceId)
            resolvedSource = source
            if (source == null) {
                if (recordFailures) refreshIfVisible(fav) {
                    dao.recordSourceCheck(it.sourceId, it.comicId, false, System.currentTimeMillis())
                }
                return false
            }
            if (!refreshIfVisible(fav)) return false
            val chapters = when (val result = source.getChapters(fav.comicId)) {
                is com.example.source.SourceResult.Success -> result.data
                is com.example.source.SourceResult.Error -> throw result.exception
            }
            val top = ComicReadingLogic.ordered(chapters).lastOrNull()
            var written = false
            val visible = refreshIfVisible(fav) { fresh ->
                val changed = ComicReadingLogic.isNewChapterObserved(fresh.latestChapterId, fresh.latestChapterTitle, top)
                val now = System.currentTimeMillis()
                written = dao.updateChapterSnapshot(fresh.sourceId, fresh.comicId, fresh.favoritedAt,
                    top?.chapter?.id ?: fresh.latestChapterId,
                    top?.chapter?.title ?: fresh.latestChapterTitle,
                    if (changed) now else fresh.latestChapterUpdateAt, now) == 1
            }
            return visible && written
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A timeout/login/parse failure is not proof the source was removed.
            if (recordFailures && resolvedSource != null) refreshIfVisible(fav) {
                dao.recordSourceCheck(it.sourceId, it.comicId, true, System.currentTimeMillis())
            }
            return false
        }
    }

    /** 检查更新。返回本次可见并排入队列的条数，不含被锁定的记录。 */
    suspend fun checkUpdates(force: Boolean = false): Int = withContext(Dispatchers.IO) {
        if (checking) return@withContext 0
        checking = true
        try {
            val now = System.currentTimeMillis()
            val targets = dao.allFavoritesSync().filter {
                (force || !it.sourceAlive || now - it.lastCheckedAt > UPDATE_CHECK_INTERVAL_MS) &&
                    (categoryStore == null || refreshIfVisible(it))
            }
            targets.forEach { fav ->
                repoScope.launch { updateGate.withPermit { refreshFavorite(fav, recordFailures = true) } }
            }
            targets.size
        } finally {
            checking = false
        }
    }

    /** 来源失效后重试单本。 */
    suspend fun retrySource(sourceId: String, comicId: String): Boolean = withContext(Dispatchers.IO) {
        val target = dao.favorite(sourceId, comicId) ?: return@withContext false
        updateGate.withPermit { refreshFavorite(target, recordFailures = false) }
    }
}

private fun serialStatusOf(raw: String?): String = when (raw?.trim()?.lowercase()) {
    "completed", "finished", "已完结", "完结", "已完結", "完結" -> SerialStatus.COMPLETED.code
    "ongoing", "连载中", "連載中", "连载", "連載" -> SerialStatus.ONGOING.code
    "hiatus", "paused", "暂停", "暫停", "休刊" -> SerialStatus.HIATUS.code
    else -> SerialStatus.UNKNOWN.code
}
