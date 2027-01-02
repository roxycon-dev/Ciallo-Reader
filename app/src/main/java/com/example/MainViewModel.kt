package com.example

import com.example.i18n.tr

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.*
import com.example.source.isComicSource
import com.example.source.withComicDetail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)
    val prefs = PreferencesManager(application)
    // 懒初始化：等下面的 godRepository 就绪后再建（备份导出要带上神回元数据）
    val backupManager by lazy { BackupManager(application, prefs, godRepository) }
    val webDavSync by lazy { com.example.sync.webdav.WebDavSyncManager.get(application) }
    val ttsManager = TtsManager(application)
    private val readingTimeMutex = kotlinx.coroutines.sync.Mutex()
    val repository: BookRepository = BookRepository(application, database.bookDao()).also { it.categoryGrants = ::categoryGrants }
    internal val categoryUi by lazy {
        CategoryCoordinator(viewModelScope, database, ::categoryGrants) { _favoriteActionMessage.value = it }
    }

    internal fun categoryGrants(): CoverAccess = CoverAccess(
        privacyEnabled = privacyModeEnabled.value,
        unlockedCategoryIds = unlockedCategoryIds.value,
        favoritesLocked = privacyModeEnabled.value && favoritesProtected.value && !favoritesUnlocked.value,
        hiddenBookIds = pendingBookDeletions.hiddenSnapshot(),
    )

    /* ══════════════ 神回（GodMoment） ══════════════
     * 与 GodMomentViewModel 共享同一个 Room 库：统计页 / 全屏排行榜用这里的
     * StateFlow，阅读器内的窗口用 GodMomentViewModel —— 两处读写同一张表，
     * 增删改后自动同步。 */
    val godRepository = com.example.god.GodMomentRepository(
        application,
        database.godMomentDao(),
    )
    val godSettings = com.example.god.GodMomentSettingsStore(application)
    /**
     * 神回流：用 WhileSubscribed 而不是 Eagerly —— Eagerly 会在 ViewModel
     * 构造的瞬间就去查库，一旦数据库侧有任何异常，未捕获异常会直接把进程带崩
     * （表现为"一打开就闪退"）。改为有人订阅才查，且上游已带 catch 兜底。
     */
    val godMoments: StateFlow<List<com.example.god.GodMomentEntity>> =
        godRepository.observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Survive an immediate Back. Both ranking surfaces read this same DataStore. */
    fun setGodRankingStyle(style: com.example.god.GodRankingStyle) {
        viewModelScope.launch {
            try {
                godSettings.setRankingStyle(style)
            } catch (_: java.io.IOException) {
                com.example.ui.components.AppToast.makeText(
                    getApplication<Application>(), tr("设置保存失败"), android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    /** 删除单个神回（含封面缓存文件清理） */
    fun deleteGodMoment(moment: com.example.god.GodMomentEntity) {
        viewModelScope.launch {
            godRepository.delete(moment.id)
            webDavSync.onAnnotationsChanged()
        }
    }

    /* ══════════════ 「我喜欢的」在线收藏（三态解耦） ══════════════
     * 收藏 / 阅读进度 / 下载 三张数据互不耦合：
     * - 取消喜欢不影响下载与阅读进度；
     * - 删除下载不影响喜欢与阅读进度；
     * - 没有来源信息的本地书不能被喜欢（入口置灰并说明原因）。
     * 书源实例由 MainActivity 注入（SourceManager 归 LibraryViewModel 持有）。
     */
    var comicSourceProvider: (suspend (String) -> com.example.source.ComicSource?)? = null

    val favoriteRepository = com.example.data.favorite.FavoriteRepository(
        dao = database.favoriteDao(),
        comicSourceOf = { sourceId -> comicSourceProvider?.invoke(sourceId) },
        scope = viewModelScope,
    ).also {
        it.catalogContext = application.applicationContext
        it.categoryStore = categoryUi.store
    }

    private val privacyAccess by lazy {
        combine(privacyModeEnabled, unlockedCategoryIds, favoritesProtected, favoritesUnlocked,
            pendingBookDeletions.hiddenBookIds) { enabled, unlocked, protected, favoritesOpen, hidden ->
            CoverAccess(enabled, unlocked, enabled && protected && !favoritesOpen, hidden)
        }
    }

    // Public shelves don't need a second full Room relation query per insertion.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val shelfPublication by lazy {
        privacyModeEnabled.flatMapLatest { enabled -> if (enabled) publicationIndex else flowOf(null) }
    }

    /** Never expose a previous session's keys or counts while re-subscribing to a locked board. */
    val favorites by lazy {
        combine(favoriteRepository.favorites, privacyAccess, shelfPublication) { entries, access, index ->
            when {
                access.favoritesLocked -> emptyList()
                !access.privacyEnabled -> entries
                else -> entries.filter { index?.allowsOnline(
                    com.example.data.favorite.favoriteKey(it.sourceId, it.comicId), access.unlockedCategoryIds,
                ) == true }
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), emptyList())
    }

    val favoriteKeys: StateFlow<Set<String>> by lazy {
        favorites.map { items -> items.mapTo(linkedSetOf()) {
            com.example.data.favorite.favoriteKey(it.sourceId, it.comicId)
        }.toSet() }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), emptySet())
    }

    val visibleBooks: StateFlow<List<Book>> by lazy {
        combine(allBooks, allCategories, privacyAccess, shelfPublication) { rows, groups, access, index ->
            if (!access.privacyEnabled) rows else {
                val policy = ShelfMembershipAccess(groups)
                rows.filter { row -> policy.allows(row, access.unlockedCategoryIds) &&
                    index?.allowsLocal(row.id, row.isComic, access.unlockedCategoryIds) == true }
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), emptyList())
    }

    val favoriteItems: StateFlow<List<com.example.data.favorite.FavoriteItem>> by lazy {
        val counts = visibleBooks.map { rows ->
            rows.asSequence().filter { it.isComic && !it.sourceId.isNullOrBlank() && !it.comicId.isNullOrBlank() }
                .groupingBy { it.sourceId to it.comicId }.eachCount()
        }.distinctUntilChanged()
        combine(favorites, favoriteRepository.progressByKey, counts) { favs, progressMap, downloaded ->
            favs.map { fav ->
                com.example.data.favorite.FavoriteItem(
                    favorite = fav,
                    progress = progressMap[com.example.data.favorite.favoriteKey(fav.sourceId, fav.comicId)],
                    downloadedChapters = downloaded[fav.sourceId to fav.comicId] ?: 0,
                )
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), emptyList())
    }

    private suspend fun finishFavorite(
        book: com.example.source.SearchBook,
        category: String,
        chapters: List<com.example.source.ComicChapter>,
        chosen: Set<Int>?,
    ): Boolean {
        if (categoryGrants().favoritesLocked) throw CategoryDenied()
        val existing = favoriteRepository.isFavorite(book.sourceId, book.id)
        val groups = if (existing) null else chosen ?: categoryUi.first(CategoryBoard.FAVORITES, category) ?: return false
        favoriteRepository.add(book, category.ifBlank { DEFAULT_CATEGORY }, chapters, groups)
        webDavSync.onFavoritesChanged()
        return true
    }

    fun chooseFavoriteGroups(book: com.example.source.SearchBook, chapters: List<com.example.source.ComicChapter>) {
        categoryUi.action {
            val current = favoriteWrite(listOf(book.sourceId to book.id)) {
                database.favoriteDao().favorite(book.sourceId, book.id)
            }
            if (current != null) categoryUi.edit(selectedFavorites = listOf(current))
            else {
                val ids = categoryUi.first(CategoryBoard.FAVORITES, forceAsk = true) ?: return@action
                toggleFavorite(book, true, chapters = chapters, chosenGroups = ids)
            }
        }
    }

    fun toggleFavorite(
        book: com.example.source.SearchBook,
        next: Boolean,
        category: String = "",
        chapters: List<com.example.source.ComicChapter> = emptyList(),
        chosenGroups: Set<Int>? = null,
    ) {
        if (categoryGrants().favoritesLocked) {
            _favoriteActionMessage.value = tr("请先解锁「我喜欢的」")
            return
        }
        if (!next) {
            categoryUi.action {
                favoriteRepository.remove(book.sourceId, book.id)
                webDavSync.onFavoritesChanged()
            }
            return
        }
        if (favoriteAddJob?.isActive == true || _favoriteAddRequest.value != null) {
            val key = "${book.sourceId}::${book.id}"
            if (_favoriteAddRequest.value?.book?.let { "${it.sourceId}::${it.id}" } != key &&
                favoriteAddQueue.none { "${it.book.sourceId}::${it.book.id}" == key }) {
                favoriteAddQueue.add(QueuedFavorite(book, category, chapters, chosenGroups))
            }
            return
        }
        favoriteAddJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val source = comicSourceProvider?.invoke(book.sourceId)
                if (source?.isComicSource != true || favoriteRepository.isFavorite(book.sourceId, book.id)) {
                    finishFavorite(book, category, chapters, chosenGroups)
                    return@launch
                }
                val access = categoryGrants()
                if (access.favoritesLocked) throw CategoryDenied()
                categoryUi.store.authorizeWork(book.sourceId, book.id, access)
                val index = if (access.privacyEnabled) PublicationIndex.build(
                    database.bookDao().getAllBooksSync(), database.bookDao().coverCategories(), emptyList()) else null
                val existing = favoriteRepository.favoritesSnapshot().filter {
                    it.sourceId != book.sourceId && (!access.privacyEnabled ||
                        index?.allowsOnline(com.example.data.favorite.favoriteKey(it.sourceId, it.comicId),
                            access.unlockedCategoryIds) == true)
                }
                if (existing.isEmpty()) {
                    finishFavorite(book, category, chapters, chosenGroups)
                    return@launch
                }
                val titleDao = database.anilistDao()
                val titles = listOf(book.title) + book.comicInfo?.alternateTitles.orEmpty()
                val mediaIds = titles.flatMap { title -> titleDao.findMediaIds(
                    com.example.source.anilist.TitleNormalizer.normalize(title),
                    com.example.source.anilist.TitleNormalizer.compact(title),
                ) }.distinct()
                val aliases = if (mediaIds.size == 1) titleDao.getRawTitlesFor(mediaIds) else emptyList()
                val candidates = com.example.data.favorite.ComicFavoriteMatching.candidates(book, existing, aliases)
                if (candidates.isEmpty()) {
                    finishFavorite(book, category, chapters, chosenGroups)
                    return@launch
                }
                if (categoryGrants() != access) throw CategoryDenied()
                _favoriteAddRequest.value = com.example.data.favorite.FavoriteAddRequest(
                    book, category, chapters, existing, candidates, chosenGroups = chosenGroups,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _favoriteActionMessage.value = e.message ?: "收藏失败，请重试"
            }
        }.also { job -> job.invokeOnCompletion { viewModelScope.launch(Dispatchers.Main) { processFavoriteAddQueue() } } }
    }

    private data class QueuedFavorite(val book: com.example.source.SearchBook, val category: String,
        val chapters: List<com.example.source.ComicChapter>, val chosen: Set<Int>?)
    private val favoriteAddQueue = java.util.concurrent.ConcurrentLinkedQueue<QueuedFavorite>()
    private fun processFavoriteAddQueue() {
        if (_favoriteAddRequest.value != null || favoriteAddJob?.isActive == true) return
        favoriteAddQueue.poll()?.let { toggleFavorite(it.book, true, it.category, it.chapters, it.chosen) }
    }
    private var favoriteAddJob: Job? = null
    private val _favoriteAddRequest = MutableStateFlow<com.example.data.favorite.FavoriteAddRequest?>(null)
    val favoriteAddRequest = _favoriteAddRequest.asStateFlow()
    private val _favoriteActionMessage = MutableStateFlow<String?>(null)
    val favoriteActionMessage = _favoriteActionMessage.asStateFlow()
    internal fun consumeFavoriteMessage(expected: String) = _favoriteActionMessage.compareAndSet(expected, null)
    fun dismissFavoriteAdd() {
        if (_favoriteAddRequest.value?.busy == true) return
        favoriteAddJob?.cancel()
        _favoriteAddRequest.value = null
        processFavoriteAddQueue()
    }

    fun confirmFavoriteAdd(replace: com.example.data.favorite.FavoriteEntity?) {
        val request = _favoriteAddRequest.value?.takeUnless { it.busy } ?: return
        _favoriteAddRequest.value = request.copy(busy = true, error = null)
        favoriteAddJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (replace == null) {
                    if (!finishFavorite(request.book, request.category, request.chapters, request.chosenGroups)) {
                        _favoriteAddRequest.value = null
                        return@launch
                    }
                    _favoriteActionMessage.value = "已收进「我喜欢的」♡"
                } else {
                    val source = comicSourceProvider?.invoke(request.book.sourceId)
                    var book = request.book
                    val chapters = request.chapters.ifEmpty {
                        when (val result = kotlinx.coroutines.withTimeout(30_000) { source?.getChapters(book.id) }) {
                            is com.example.source.SourceResult.Success -> result.data
                            is com.example.source.SourceResult.Error -> throw IllegalStateException(result.exception.message)
                            else -> throw IllegalStateException(tr("新来源暂不可用，请稍后重试"))
                        }
                    }
                    val detail = kotlinx.coroutines.withTimeoutOrNull(15_000) { source?.getDetail(book.id) }
                    if (detail is com.example.source.SourceResult.Success) book = book.withComicDetail(detail.data)
                    val report = favoriteRepository.replaceFavorite(
                        com.example.data.favorite.ComicKey(replace.sourceId, replace.comicId), book, chapters,
                    )
                    _favoriteActionMessage.value = buildString {
                        append("已替换收藏，迁移 ${report.migrated} 话阅读标记与书签")
                        if (report.unmatched > 0 || !report.resumeMatched) append("；未匹配记录仍保留在旧来源")
                        append("。新版本从对应话的第一页续读")
                    }
                }
                _favoriteAddRequest.value = null
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                _favoriteAddRequest.value = request.copy(error = "来源响应超时，旧收藏已保留，可重试或选择并存")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _favoriteAddRequest.value = request.copy(error = e.message ?: "操作失败，旧收藏已保留")
            }
        }.also { job -> job.invokeOnCompletion { viewModelScope.launch(Dispatchers.Main) { processFavoriteAddQueue() } } }
    }

    /* ───────── 「我喜欢的」的分类（与书架分类完全独立） ───────── */

    val favoriteCategories: StateFlow<List<com.example.data.favorite.FavoriteCategoryEntity>> =
        favoriteRepository.favoriteCategories

    fun addFavoriteCategory(name: String) {
        categoryUi.action { create(CategoryBoard.FAVORITES, name) }
    }

    fun renameFavoriteCategory(oldName: String, newName: String) {
        val item = favoriteCategories.value.singleOrNull { it.name == oldName }?.item() ?: return
        categoryUi.action { rename(CategoryBoard.FAVORITES, item, newName) }
    }

    fun deleteFavoriteCategory(name: String) {
        val item = favoriteCategories.value.singleOrNull { it.name == name }?.item() ?: return
        categoryUi.action { delete(CategoryBoard.FAVORITES, item) }
    }

    fun moveFavoritesToCategory(keys: List<String>, category: String) {
        val item = favoriteCategories.value.singleOrNull { it.name == category }?.item() ?: return
        val targets = favorites.value.filter { com.example.data.favorite.favoriteKey(it.sourceId, it.comicId) in keys }
        if (targets.size != keys.distinct().size) return
        val change = if (item.system) MembershipDelta(remove = targets.flatMap { it.membershipIds }.toSet())
            else MembershipDelta(add = setOf(item.id))
        categoryUi.edit(selectedFavorites = targets, direct = change)
    }

    fun removeFavorites(keys: List<String>) {
        categoryUi.action {
            favoriteRepository.removeByKeys(keys)
            webDavSync.onFavoritesChanged()
        }
    }

    /* ───────── 阅读进度：翻页防抖保存，退出/进后台强制保存 ───────── */

    private var progressSaveJob: kotlinx.coroutines.Job? = null

    /**
     * 保存漫画阅读进度。翻页时调用（自动防抖 400ms），退出阅读器 /
     * 进入后台时用 force = true 立刻落库。
     * 与是否收藏、是否下载完全无关 —— 没收藏的漫画同样记录已读状态。
     */
    fun saveComicProgress(
        sourceId: String,
        comicId: String,
        chapterId: String,
        chapterIndex: Int,
        pageIndex: Int,
        pageCount: Int,
        force: Boolean = false,
        hasUnreadPortion: Boolean = false,
    ) {
        if (sourceId.isBlank() || comicId.isBlank() || chapterId.isBlank()) return
        progressSaveJob?.cancel()
        val write: suspend () -> Unit = {
            favoriteRepository.saveProgress(
                sourceId = sourceId,
                comicId = comicId,
                chapterId = chapterId,
                chapterIndex = chapterIndex,
                pageIndex = pageIndex,
                pageCount = pageCount,
                hasUnreadPortion = hasUnreadPortion,
            )
            database.favoriteDao().progress(sourceId, comicId)?.let(webDavSync::onComicProgressUpdated)
            database.favoriteDao().chapterState(sourceId, comicId, chapterId)?.let(webDavSync::onChapterReadUpdated)
        }
        if (force) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { write() }
        } else {
            progressSaveJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                kotlinx.coroutines.delay(400)
                write()
            }
        }
    }

    /** 进入章节列表时记录"已见"快照（之后新增的章节显示「新」）。 */
    /** 详情页左滑/右滑该话卡片：切读书签（持久化到章节读状态表）。 */
    fun setChapterBookmark(sourceId: String, comicId: String, chapterId: String, chapterIndex: Int, bookmarked: Boolean, rawOffset: Int? = null) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                favoriteRepository.setChapterBookmark(sourceId, comicId, chapterId, chapterIndex, bookmarked, rawOffset)
                database.favoriteDao().chapterState(sourceId, comicId, chapterId)?.let(webDavSync::onChapterReadUpdated)
            }.onFailure {
                android.util.Log.e("MainViewModel", "章节书签写入失败", it)
            }
        }
    }

    fun markComicSeen(sourceId: String, comicId: String, chapters: List<com.example.source.ComicChapter>) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            favoriteRepository.markSeen(sourceId, comicId, chapters)
        }
    }

    /** 手动标记某章已读/未读（长按章节）。 */
    fun markComicChapterRead(
        sourceId: String,
        comicId: String,
        chapterId: String,
        chapterIndex: Int,
        read: Boolean,
    ) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            favoriteRepository.markChapter(sourceId, comicId, chapterId, chapterIndex, read)
            database.favoriteDao().chapterState(sourceId, comicId, chapterId)?.let(webDavSync::onChapterReadUpdated)
        }
    }

    /** 「将以上全部标记为已读」。 */
    fun markComicChaptersReadUpTo(sourceId: String, comicId: String, maxIndex: Int) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            favoriteRepository.markChaptersReadUpTo(sourceId, comicId, maxIndex)
        }
    }

    /**
     * 换源迁移：把收藏 / 进度 / 已读状态按「阅读序号」搬到新源的这本上。
     * 只有用户显式确认了候选来源才调用（见 [com.example.ui.favorite.SourceMigrateSheet]）。
     */
    fun migrateComic(
        fromSourceId: String,
        fromComicId: String,
        toSourceId: String,
        toComicId: String,
        newChapters: List<com.example.source.ComicChapter> = emptyList(),
    ) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            favoriteRepository.migrateByOrder(
                from = com.example.data.favorite.ComicKey(fromSourceId, fromComicId),
                to = com.example.data.favorite.ComicKey(toSourceId, toComicId),
                newChapters = newChapters,
            )
        }
    }

    fun checkFavoriteUpdates(force: Boolean = false) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            favoriteRepository.checkUpdates(force)
        }
    }

    /* ── 隐私模式（第七轮第 6.4/6.5 条） ── */
    val privacy = PrivacyManager(application)

    /** 隐私模式开关状态（重启后保持——受保护分类仍需 PIN 验证） */
    private val _privacyModeEnabled = MutableStateFlow(privacy.isEnabled())
    val privacyModeEnabled: StateFlow<Boolean> = _privacyModeEnabled.asStateFlow()

    /** 受保护分类名集合（数据源 = categories.isProtected，随 DB Flow 自动更新） */
    val protectedCategoryNames: StateFlow<Set<String>> = allCategoriesProtected()

    /** 本次进程内已通过 PIN 验证解锁的分类 id（重启 App 即失效，需重新验证） */
    private val _unlockedCategoryIds = MutableStateFlow<Set<Int>>(emptySet())
    val unlockedCategoryIds: StateFlow<Set<Int>> = _unlockedCategoryIds.asStateFlow()

    // allBooks is a UI list: its cover scan can lag and pending deletes are missing.
    // Only privacy-sensitive public surfaces subscribe to the unfiltered key projection.
    internal val publicationIndex: StateFlow<PublicationIndex?> by lazy {
        publicationIndexFlow(
            viewModelScope, repository.allBooks, repository.allCategories, database.favoriteDao().favoriteKeys(),
        )
    }

    private fun allCategoriesProtected(): StateFlow<Set<String>> = repository.allCategories
        .map { cats -> cats.filter { it.isProtected }.map { it.name }.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private val _autoNightMode = MutableStateFlow(prefs.autoNightMode)
    val autoNightMode: StateFlow<Boolean> = _autoNightMode.asStateFlow()

    private val _darkThemeMode = MutableStateFlow(prefs.darkThemeMode)
    val darkThemeMode: StateFlow<Int> = _darkThemeMode.asStateFlow()

    private val _blueLightFilter = MutableStateFlow(prefs.blueLightFilter)
    val blueLightFilter: StateFlow<Boolean> = _blueLightFilter.asStateFlow()

    private val _blueLightAlpha = MutableStateFlow(prefs.blueLightAlpha)
    val blueLightAlpha: StateFlow<Float> = _blueLightAlpha.asStateFlow()

    private val _screenOrientationLock = MutableStateFlow(prefs.screenOrientationLock)
    val screenOrientationLock: StateFlow<Int> = _screenOrientationLock.asStateFlow()

    private val _hapticsEnabled = MutableStateFlow(prefs.hapticsEnabled)
    val hapticsEnabled: StateFlow<Boolean> = _hapticsEnabled.asStateFlow()

    private val _colorPrimaryIndex = MutableStateFlow(prefs.colorPrimaryIndex)
    val colorPrimaryIndex: StateFlow<Int> = _colorPrimaryIndex.asStateFlow()

    private val _colorSecondaryIndex = MutableStateFlow(prefs.colorSecondaryIndex)

    /** 封面有效性缓存：避免每次书架数据变更都重新 file.exists() 全部书籍。 */
    private val coverValidCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    val colorSecondaryIndex: StateFlow<Int> = _colorSecondaryIndex.asStateFlow()

    private val _renderQuality = MutableStateFlow(prefs.renderQuality)
    val renderQuality: StateFlow<Int> = _renderQuality.asStateFlow()

    fun updateRenderQuality(quality: Int) {
        prefs.renderQuality = quality.coerceIn(-1, 3)
        _renderQuality.value = prefs.renderQuality
    }

    fun updateAutoNightMode(enabled: Boolean) {
        prefs.autoNightMode = enabled
        _darkThemeMode.value = prefs.darkThemeMode
        _autoNightMode.value = prefs.autoNightMode
    }

    fun updateDarkThemeMode(mode: Int) {
        prefs.darkThemeMode = mode
        _darkThemeMode.value = prefs.darkThemeMode
        _autoNightMode.value = prefs.autoNightMode
    }

    fun updateBlueLightFilter(enabled: Boolean) {
        prefs.blueLightFilter = enabled
        _blueLightFilter.value = enabled
    }

    fun updateBlueLightAlpha(alpha: Float) {
        prefs.blueLightAlpha = alpha
        _blueLightAlpha.value = alpha
    }

    fun updateScreenOrientationLock(mode: Int) {
        prefs.screenOrientationLock = mode
        _screenOrientationLock.value = mode
    }

    fun updateHapticsEnabled(enabled: Boolean) {
        prefs.hapticsEnabled = enabled
        _hapticsEnabled.value = enabled
    }

    fun updateColorTheme(primary: Int, secondary: Int) {
        prefs.colorPrimaryIndex = primary
        prefs.colorSecondaryIndex = secondary
        _colorPrimaryIndex.value = primary
        _colorSecondaryIndex.value = secondary
    }

    // 注意：init 块必须位于其访问的全部属性声明之后——Kotlin 按声明顺序执行
    // 初始化，launch(Dispatchers.IO) 的协程可能在构造函数完成前并发执行，
    // 若 _streakDays 等字段尚未初始化则在该协程里读到 null（高负载下实测
    // 触发 FATAL NPE，MainViewModel$3），故 init 移至文件后部声明。
    private val _totalReadTimeSeconds = MutableStateFlow(prefs.totalReadTimeSeconds)
    val totalReadTimeSeconds: StateFlow<Long> = _totalReadTimeSeconds.asStateFlow()

    /**
     * 今日已阅读秒数（第七轮第 4 条修复）：
     * 旧版书架统计卡片把全生命周期累计值 [totalReadTimeSeconds] 标成"今日已阅读"，
     * 数字只会单调增长、永不清零——分钟数"不对"的直接根因。
     * 此流读取 prefs 的 daily_read_time_<今天> 键，随每次 [recordTime] 实时累加。
     */
    private val _todayReadSeconds = MutableStateFlow(
        prefs.getDailyReadTime(
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
        )
    )
    val todayReadSeconds: StateFlow<Long> = _todayReadSeconds.asStateFlow()

    private val _streakDays = MutableStateFlow(0)
    val streakDays: StateFlow<Int> = _streakDays.asStateFlow()

    private val shelfImportMutex = Mutex()
    private val _importProgress = MutableStateFlow<BookImportProgress?>(null)
    private val stagingProgress = MutableStateFlow<BookImportProgress?>(null)
    val importProgress = combine(_importProgress, stagingProgress) { active, staging -> active ?: staging }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** Imports and restores share one refresh signal, independent of any Activity. */
    private val _restoreCompleted = MutableStateFlow(0)
    val restoreCompleted: StateFlow<Int> = _restoreCompleted

    /** 自动备份：写在用户选的公共目录，卸载重装后靠它把书源和下载的书找回来。 */
    val autoBackup by lazy { com.example.data.AutoBackup(application, backupManager) }

    private val _restoreOffer = MutableStateFlow<com.example.data.AutoBackupStore.Snapshot?>(null)
    val restoreOffer: StateFlow<com.example.data.AutoBackupStore.Snapshot?> = _restoreOffer

    private val _restoreBusy = MutableStateFlow(false)
    val restoreBusy: StateFlow<Boolean> = _restoreBusy

    private fun launchStartupTask(stage: String, task: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            diagnosedStartupTask(getApplication(), stage, task)
        }
    }

    init {
        com.example.source.zlibrary.network.ZLibraryDns.INSTANCE.watchNetwork(application)
        launchStartupTask("default-books") {
            repository.checkAndSeedDefaultBooks()
        }
        launchStartupTask("default-category") {
            // 第七轮第 6.1 条：默认分类幂等种子（迁移兜底；书架始终至少有一个分类）
            repository.ensureDefaultCategory()
        }
        launchStartupTask("library-maintenance") {
            // 存量超大章节自动拆分（与本地导入书一致，修复旧下载书的打开卡顿/闪退）
            delay(5_000)
            importProgress.first { it == null }
            repository.splitOversizedChaptersInLibrary()
            repository.cleanupOrphanFiles()
        }
        launchStartupTask("reading-streak") {
            val streak = prefs.calculateStreak()
            _streakDays.value = streak
        }
        launchStartupTask("auto-backup") {
            offerRestoreIfNeeded()
        }
    }

    /* ── 多选删除的撤销窗口 ──
     * 提交必须挂在 ViewModel 级作用域上：挂在 rememberCoroutineScope 上时，
     * 退出书架界面协程就被取消，且隐藏状态也应由 ViewModel 统一持有。
     * 每批一个独立 token，连续删多批互不覆盖。 */
    private val deletionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingBookDeletions: PendingBookDeletions = PendingBookDeletions(
        scope = deletionScope,
        delayMs = 10_500L,
        deleteBook = { repository.deleteBook(it) },
        awaitRemoved = { ids ->
            kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                repository.allBooks.first { dbBooks ->
                    val dbIds = dbBooks.mapTo(HashSet()) { it.id }
                    ids.none { it in dbIds }
                }
            }
        },
    )

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val allBooks: StateFlow<List<Book>> = combine(
        // Keep the last shelf behind the batch dialog. Re-subscription reads the
        // committed rows even on cancellation. Privacy checks remain independently live.
        _importProgress.map { (it?.total ?: 0) > 1 }.distinctUntilChanged()
            .combine(restoreCompleted) { busy, _ -> busy }
            .flatMapLatest { busy -> if (busy) emptyFlow() else repository.allBooks },
        pendingBookDeletions.hiddenBookIds,
    ) { books, hiddenIds ->
        if (hiddenIds.isEmpty()) books else books.filter { it.id !in hiddenIds }
    }
        .map { books ->
            // Paths are immutable, but a deleted/replaced backup must not leave a
            // permanent positive hit. A whole comic shares one stat per emission.
            val custom = HashMap<String, Boolean>()
            books.map { book ->
                val path = book.customCoverUri?.takeIf { key ->
                    custom.getOrPut(key) {
                        customCoverFile(application.filesDir, key)?.let { it.isFile && it.length() > 0L } == true
                    }
                }
                val key = book.coverUri
                val valid = path != null || (!key.isNullOrBlank() && coverValidCache.getOrPut(key) {
                    java.io.File(key.removePrefix("file://")).exists()
                })
                if (valid == book.isCoverValid && path == book.customCoverUri) book
                else book.copy(customCoverUri = path, isCoverValid = valid)
            }
        }
        .flowOn(kotlinx.coroutines.Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val allCategories: StateFlow<List<CategoryEntity>> = repository.allCategories.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val allReadingRecords: StateFlow<List<ReadingRecord>> = repository.allReadingRecords.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )
    val readingTitles: StateFlow<Set<String>> by lazy {
        combine(database.bookDao().getReadingTitles(), visibleBooks, privacyAccess) { titles, visible, grant ->
            if (!grant.privacyEnabled) titles.toSet() else titles.toSet().intersect(visible.mapTo(hashSetOf()) { it.title })
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), emptySet())
    }
    val allReadingSessions: StateFlow<List<ReadingSession>> = repository.allReadingSessions.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _selectedBook = MutableStateFlow<Book?>(null)
    val selectedBook: StateFlow<Book?> = _selectedBook

    private val _chapters = MutableStateFlow<List<Chapter>>(emptyList())
    val chapters: StateFlow<List<Chapter>> = _chapters
    private val _readerLoading = MutableStateFlow(false)
    val readerLoading: StateFlow<Boolean> = _readerLoading
    private val _readerLoadError = MutableStateFlow<String?>(null)
    val readerLoadError: StateFlow<String?> = _readerLoadError

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks

    private val _highlights = MutableStateFlow<List<Highlight>>(emptyList())
    val highlights: StateFlow<List<Highlight>> = _highlights

    private val _searchResults = MutableStateFlow<List<SearchResultItem>>(emptyList())
    val searchResults: StateFlow<List<SearchResultItem>> = _searchResults

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching

    private val _importStatusMessage = MutableStateFlow<String?>(null)
    val importStatusMessage: StateFlow<String?> = _importStatusMessage

    private var cachedMetadataList = emptyList<Chapter>()
    private var chapterMapping: LogicalChapterBook? = null
    private var lastLoadedBookId: Int? = null
    private var lastLoadedChapterIndex: Int? = null
    private val _loadedChapterIndices = MutableStateFlow<Set<Int>>(emptySet())
    val loadedChapterIndices: StateFlow<Set<Int>> = _loadedChapterIndices
    private var readerSelectionToken = 0
    private var readerSelectionJob: Job? = null
    private var readerContentJob: Job? = null
    private var bookmarkCollectJob: Job? = null
    private var highlightCollectJob: Job? = null
    private var selectedSourceBook: Book? = null

    private fun loadActiveChaptersContent(bookId: Int, currentLogicalIdx: Int) {
        readerContentJob?.cancel()
        val token = readerSelectionToken
        val mapping = chapterMapping
        val metadata = cachedMetadataList
        val previous = _chapters.value
        val loaded = _loadedChapterIndices.value
        val needsCurrentChapter = currentLogicalIdx !in _loadedChapterIndices.value
        _readerLoading.value = needsCurrentChapter
        readerContentJob = viewModelScope.launch {
            try {
                check(metadata.isNotEmpty() && mapping != null) { "没有可读取的章节" }

                val window = loadReaderChapterWindow(mapping, currentLogicalIdx, previous, loaded) { orders ->
                    repository.getChaptersByOrders(bookId, orders)
                }
                if (token != readerSelectionToken || _selectedBook.value?.id != bookId ||
                    lastLoadedChapterIndex != currentLogicalIdx) return@launch
                _chapters.value = window.chapters
                _loadedChapterIndices.value = window.loaded
                _readerLoadError.value = null
                _readerLoading.value = false
                android.util.Log.d("BookImport", "[MainViewModel] Loaded chapter window: ${window.loaded}")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if(t is CancellationException) throw t
                android.util.Log.e("BookImport", "[MainViewModel] Error lazy loading active chapters content", t)
                if (token == readerSelectionToken && _selectedBook.value?.id == bookId &&
                    lastLoadedChapterIndex == currentLogicalIdx && needsCurrentChapter) {
                    _readerLoadError.value = t.localizedMessage ?: "章节加载失败"
                    _readerLoading.value = false
                }
            }
        }
    }

    internal fun localListeningContinuation(bookId: Int, title: String, indent: Boolean):
        (suspend (ListeningChapter) -> ListeningChapter?)? {
        val mapping = chapterMapping?.takeIf { lastLoadedBookId == bookId } ?: return null
        return { previous ->
            withContext(Dispatchers.Default) {
                var next = (previous.chapterKey.toIntOrNull() ?: return@withContext null) + 1
                while (next in mapping.chapters.indices) {
                    val orders = mapping.logicalToPhysicalOrders[next].asList()
                    val rows = repository.getChaptersByOrders(bookId, orders).associateBy { it.chapterOrder }
                    check(orders.all { it in rows })
                    // Preserve the formatting of every physical part (e.g. hidden ruby, centred poems).
                    // Background speech uses the same projection as the reader, not a second indentation pass.
                    val chapter = mergeChapterParts(mapping.chapters[next], orders.map(rows::getValue))
                    val display = formatNovelReadingText(
                        chapter.content, indent, decodeBookSpans(chapter.formatting), prefs.showRuby,
                    )
                    val paragraphs = spokenParagraphs(com.example.ui.reader.convertReaderChinese(display, prefs.chineseConversion))
                    if (paragraphs.isNotEmpty()) {
                        return@withContext ListeningChapter(previous.bookKey, next.toString(), title,
                            mapping.chapters[next].title, paragraphs, cover = previous.cover, author = previous.author)
                    }
                    next++
                }
                null
            }
        }
    }

    suspend fun restoreReader(bookId: Int): Boolean = restoreReader(bookId, null)

    internal suspend fun restoreReader(bookId: Int, expected: Book?): Boolean {
        val book = database.bookDao().getBookById(bookId) ?: return false
        if (expected != null && (book.addedTime != expected.addedTime || book.filePath != expected.filePath)) return false
        val access = categoryGrants()
        if (book.id in access.hiddenBookIds) return false
        if (access.privacyEnabled && !ShelfMembershipAccess(database.bookDao().coverCategories())
                .allows(book, access.unlockedCategoryIds)) return false
        if (access != categoryGrants()) return false
        if (_selectedBook.value?.let { it.id == bookId && it.filePath == book.filePath && it.addedTime == book.addedTime } == true) return true
        selectBook(book)
        return true
    }

    private var selectionEpoch = ContentMutationGate.epoch

    fun selectBook(book: Book) {
        selectionEpoch = ContentMutationGate.epoch
        selectWithPosition(progress.restore(book))
    }

    private fun selectWithPosition(book: Book) {
        searchJob?.cancel()
        _searchResults.value = emptyList()
        _isSearching.value = false
        readerSelectionToken++
        readerSelectionJob?.cancel()
        readerContentJob?.cancel()
        bookmarkCollectJob?.cancel()
        highlightCollectJob?.cancel()
        selectedSourceBook = book
        cachedMetadataList = emptyList()
        chapterMapping = null
        lastLoadedBookId = null
        lastLoadedChapterIndex = null
        _loadedChapterIndices.value = emptySet()
        _chapters.value = emptyList()
        _bookmarks.value = emptyList()
        _highlights.value = emptyList()
        _readerLoadError.value = null
        _readerLoading.value = true
        _selectedBook.value = book
        val token = readerSelectionToken
        readerSelectionJob = viewModelScope.launch {
            try {
                android.util.Log.d("BookImport", "[MainViewModel] Selecting book: ${book.title}, isComic: ${book.isComic}")
                if (book.isComic) {
                    // For comics, load all chapters directly since their content is just image file paths (very small)
                    if (token != readerSelectionToken) return@launch
                    chapterMapping = null
                    collectAnnotations(book.id)
                    repository.getChaptersForBook(book.id).collect {
                        if (token != readerSelectionToken) return@collect
                        _chapters.value = it
                        _readerLoading.value = false
                    }
                } else {
                    // For novels, use lazy loading
                    // 老书首次打开时懒迁移内嵌图片（EPUB/FB2/DOCX/MOBI）：
                    // 成功返回带图新章节的书，失败/无需迁移返回 null 继续用原书
                    val migratedBook = try {
                        repository.migrateInlineImagesIfNeeded(book)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                    val effectiveBook = migratedBook ?: book
                    try {
                        repository.recoverBookLayout(effectiveBook)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        android.util.Log.w("BookImport", "Could not restore EPUB layout", failure)
                    }
                    val metadata = repository.getChaptersMetadataList(effectiveBook.id)
                    val logical = withContext(Dispatchers.Default) { ChapterMerger.buildLogicalChapters(metadata) }
                    check(logical.chapters.isNotEmpty()) { "这本书没有可读取的章节" }
                    if (token != readerSelectionToken || _selectedBook.value?.id != book.id) return@launch
                    cachedMetadataList = logical.chapters
                    chapterMapping = logical
                    lastLoadedBookId = effectiveBook.id

                    val physicalStart = effectiveBook.currentChapterIndex.coerceAtLeast(0)
                    val logicalStart = logical.logicalIndexOf(physicalStart)
                        .coerceIn(0, logical.chapters.lastIndex)
                    val logicalOffset = logical.logicalOffsetOf(physicalStart, effectiveBook.scrollOffset)
                    lastLoadedChapterIndex = logicalStart
                    _selectedBook.value = effectiveBook.copy(
                        currentChapterIndex = logicalStart,
                        scrollOffset = logicalOffset
                    )
                    collectAnnotations(effectiveBook.id)
                    loadActiveChaptersContent(effectiveBook.id, logicalStart)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                android.util.Log.e("BookImport", "[MainViewModel] Error selecting book ${book.title}", t)
                if (token == readerSelectionToken) {
                    _readerLoadError.value = t.localizedMessage ?: "书籍加载失败"
                    _readerLoading.value = false
                }
            }
        }
    }

    fun retrySelectedBook() {
        val source = selectedSourceBook ?: return
        val token = readerSelectionToken
        viewModelScope.launch {
            val fresh = database.bookDao().getBookById(source.id) ?: source
            if (token == readerSelectionToken && _selectedBook.value?.id == source.id) {
                selectBook(fresh)
            }
        }
    }

    /** 切章立刻启动正文读取，不能等待进度写库完成。 */
    fun ensureActiveChapter(bookId: Int, logicalIndex: Int) {
        if (_selectedBook.value?.id != bookId || lastLoadedBookId != bookId ||
            logicalIndex !in cachedMetadataList.indices || lastLoadedChapterIndex == logicalIndex) return
        lastLoadedChapterIndex = logicalIndex
        _readerLoadError.value = null
        _selectedBook.value = _selectedBook.value?.copy(currentChapterIndex = logicalIndex, scrollOffset = 0)
        loadActiveChaptersContent(bookId, logicalIndex)
    }

    private fun collectAnnotations(bookId: Int) {
        bookmarkCollectJob = viewModelScope.launch {
            repository.getBookmarksForBook(bookId).collect { list ->
                val mapping = chapterMapping
                _bookmarks.value = if (mapping == null) {
                    list
                } else {
                    list.map { bm ->
                        val li = mapping.logicalIndexOf(bm.chapterIndex)
                        val off = mapping.logicalOffsetOf(bm.chapterIndex, bm.scrollOffset)
                        if (li == bm.chapterIndex && off == bm.scrollOffset) {
                            val cleanTitle = ChapterMerger.cleanSplitTitle(bm.title)
                            if (cleanTitle == bm.title) bm else bm.copy(title = cleanTitle)
                        } else {
                            bm.copy(chapterIndex = li, scrollOffset = off,
                                rawOffset = bm.rawOffset?.let { mapping.logicalOffsetOf(bm.chapterIndex, it) },
                                title = ChapterMerger.cleanSplitTitle(bm.title))
                        }
                    }
                }
            }
        }
        highlightCollectJob = viewModelScope.launch {
            repository.getHighlightsForBook(bookId).collect { list ->
                val mapping = chapterMapping
                _highlights.value = if (mapping == null) {
                    list
                } else {
                    list.map { h ->
                        val li = mapping.logicalIndexOf(h.chapterIndex)
                        if (li == h.chapterIndex) h else h.copy(chapterIndex = li)
                    }
                }
            }
        }
    }

    fun moveBookToCategory(book: Book, newCategory: String) {
        val group = allCategories.value.singleOrNull { it.name == newCategory }?.item() ?: return
        val delta = if (group.system) MembershipDelta(remove = book.membershipIds)
            else MembershipDelta(add = setOf(group.id))
        categoryUi.edit(selectedBooks = listOf(book), direct = delta)
    }


    internal class ImportResult(val report: BookImportReport, val retry: (() -> Unit)? = null)
    private val pendingReports = ArrayDeque<ImportResult>()
    private val _importReport = MutableStateFlow<ImportResult?>(null)
    internal val importReport = _importReport.asStateFlow()

    private fun showImportReport(result: ImportResult) {
        if (_importReport.value == null) _importReport.value = result else pendingReports.addLast(result)
    }

    fun clearImportReport() { _importReport.value = pendingReports.removeFirstOrNull() }


    internal sealed interface ExternalImportDestination {
        class Open(val book: Book, val existing: Boolean) : ExternalImportDestination
        class Shelf : ExternalImportDestination
        class Failure(val message: String) : ExternalImportDestination
    }

    private val _externalImportDestinations = MutableStateFlow<List<ExternalImportDestination>>(emptyList())
    internal val externalImportDestinations = _externalImportDestinations.asStateFlow()

    internal fun consumeExternalImport(destination: ExternalImportDestination) {
        _externalImportDestinations.update { it - destination }
    }

    private data class SharedFile(
        val uri: Uri, val name: String, val staged: Result<IncomingIntentRouter.Staged>,
    )

    internal fun importExternal(request: IncomingIntentRouter.Request) = importExternal(request, null)

    private fun importExternal(request: IncomingIntentRouter.Request, retryGroups: Set<Int>?) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            if (request.batch) _externalImportDestinations.update { it + ExternalImportDestination.Shelf() }
            val staged = mutableListOf<IncomingIntentRouter.Staged>()
            var staging = request.batch
            try {
                // Take ownership of every temporary URI before waiting for another shelf import.
                val files = withContext(Dispatchers.IO) {
                    val directory = java.io.File(app.cacheDir, "incoming-books")
                    val publish = importProgressPublisher { stagingProgress.value = it }
                    request.uris.mapIndexed { index, uri ->
                        if (request.batch) publish(BookImportProgress(index, request.uris.size, "准备导入"))
                        val name = IncomingIntentRouter.displayName(app.contentResolver, uri)
                        val result = try {
                            val file = IncomingIntentRouter.stage(app.contentResolver, directory, uri, request.mime, name)
                            staged.add(file)
                            Result.success(file)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            Result.failure(failure)
                        }
                        SharedFile(uri, name, result)
                    }
                }
                if (staging) stagingProgress.value = null
                staging = false
                val books = files.mapNotNull { shared ->
                    val backup = shared.staged.getOrNull()?.takeIf { it.backup } ?: return@mapNotNull shared
                    if (com.example.transfer.TransferManager.get(app).openShared(backup.file)) {
                        staged.remove(backup)
                        null
                    } else shared.copy(staged = Result.failure(IllegalStateException(tr("正在处理另一份设备迁移文件"))))
                }
                if (books.isEmpty()) return@launch
                shelfImportMutex.withLock {
                    var opened: ExternalImportDestination.Open? = null
                    try {
                        repository.ensureDefaultCategory()
                        val destination = if (request.batch) {
                            retryGroups ?: categoryUi.first(CategoryBoard.SHELF) ?: return@withLock
                        } else null
                        val failed = mutableListOf<Uri>()
                        val index = repository.newImportIndex()
                        val report = withContext(Dispatchers.IO) {
                            importPreparedBatch(
                                items = books,
                                onProgress = importProgressPublisher {
                                    if (request.batch) _importProgress.value = it
                                },
                                onFailure = { failed += it.uri },
                                prepare = { shared, reportName ->
                                    reportName(shared.name)
                                    val file = shared.staged.getOrThrow()
                                    repository.prepareImport(
                                        uri = Uri.fromFile(file.file),
                                        fileName = file.name,
                                        index = index,
                                        externalDigest = file.digest,
                                        deleteStagedOnClose = true,
                                    )
                                },
                                commit = { prepared ->
                                    var existing = false
                                    val book = repository.commitPrepared(
                                        prepared = prepared,
                                        index = index,
                                        firstGroups = destination,
                                        onExisting = { existing = true },
                                    ).getOrThrow()
                                    if (!request.batch) opened = ExternalImportDestination.Open(book, existing)
                                },
                            )
                        }
                        if (request.batch) {
                            index.firstAdded?.let { categoryUi.revealImport(it) }
                            val retry = failed.takeIf { it.isNotEmpty() }?.let { request.copy(uris = it) }
                            showImportReport(ImportResult(report, retry?.let { { importExternal(it, destination) } }))
                        } else {
                            val destination = opened ?: ExternalImportDestination.Failure(report.message())
                            _externalImportDestinations.update { it + destination }
                        }
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        _externalImportDestinations.update {
                            it + ExternalImportDestination.Failure(failure.message ?: tr("导入失败"))
                        }
                    } finally {
                        _importProgress.value = null
                    }
                }
            } finally {
                if (staging) stagingProgress.value = null
                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { staged.forEach { it.file.delete() } }
            }
        }
    }

    fun importBooks(uris: List<Uri>, category: String = "") {
        enqueueBooks(uris.distinct(), category, null)
    }

    private fun enqueueBooks(files: List<Uri>, category: String, retryGroups: Set<Int>?) {
        if (files.isEmpty()) return
        viewModelScope.launch {
            shelfImportMutex.withLock {
                try {
                    repository.ensureDefaultCategory()
                    val destination = retryGroups ?: categoryUi.first(CategoryBoard.SHELF, category.takeUnless { it in setOf("全部", "未分类") })
                        ?: return@launch
                    _importProgress.value = BookImportProgress(0, files.size, "准备导入")
                    val failed = mutableListOf<Uri>()
                    val index = repository.newImportIndex()
                    val report = withContext(Dispatchers.IO) {
                        importPreparedBatch(
                            items = files,
                            onProgress = importProgressPublisher { _importProgress.value = it },
                            onFailure = { failed += it },
                            prepare = { uri, reportName ->
                                val resolver = getApplication<Application>().contentResolver
                                val name = IncomingIntentRouter.displayName(resolver, uri)
                                reportName(name)
                                repository.prepareImport(uri, name, index)
                            },
                            commit = { prepared ->
                                repository.commitPrepared(prepared, index, firstGroups = destination).getOrThrow()
                            },
                        )
                    }
                    index.firstAdded?.let { categoryUi.revealImport(it) }
                    when {
                        failed.isNotEmpty() -> showImportReport(ImportResult(report) {
                            enqueueBooks(failed, category, destination)
                        })
                        files.size > 1 -> showImportReport(ImportResult(report))
                        else -> _importStatusMessage.value = report.message()
                    }
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    _importStatusMessage.value = failure.message ?: tr("导入失败")
                } finally {
                    _importProgress.value = null
                }
            }
        }
    }

    internal fun consumeImportMessage(expected: String) = _importStatusMessage.compareAndSet(expected, null)

    /** 启动阶段调用：能自动备份就备一份，书架为空且目录里有备份时提示恢复。 */
    suspend fun offerRestoreIfNeeded() {
        autoBackup.restoreCandidate()?.let { latest ->
            if (_importProgress.value == null && database.bookDao().getBooksCount() == 0) {
                autoBackup.markRestoreOffered()
                _restoreOffer.value = latest
            }
            return
        }
        // Let the first shelf render and any immediate picker/share complete first.
        delay(15_000)
        importProgress.first { it == null }
        autoBackup.runIfDue()
    }

    internal fun libraryRestored() {
        _unlockedCategoryIds.value = emptySet()
        _favoritesUnlocked.value = false
        _favoritesProtected.value = prefs.favoritesProtected
        categoryUi.prompt.value?.reply?.complete(null)
        coverValidCache.clear()
        _restoreCompleted.update { it + 1 }
    }

    fun dismissRestoreOffer() {
        if (_restoreBusy.value) return
        _restoreOffer.value = null
    }

    /** 用备份目录里最新的那份覆盖恢复。 */
    fun acceptRestore() {
        val snapshot = _restoreOffer.value ?: return
        if (!_restoreBusy.compareAndSet(false, true)) return
        _restoreOffer.value = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                shelfImportMutex.withLock {
                    autoBackup.restore(snapshot.name)
                    libraryRestored()
                }
                _importStatusMessage.value = "已从备份恢复"
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _importStatusMessage.value = e.message ?: "恢复失败"
            } finally {
                _restoreBusy.value = false
            }
        }
    }

    /** 用户自己挑备份文件（重装后目录授权已失效时走这里）。 */
    fun restoreFromUri(uri: android.net.Uri) {
        if (!_restoreBusy.compareAndSet(false, true)) return
        _restoreOffer.value = null
        viewModelScope.launch(Dispatchers.IO) {
            val temp = java.io.File(getApplication<android.app.Application>().filesDir, "picked_restore_${System.nanoTime()}.zip")
            try {
                val copied = getApplication<android.app.Application>().contentResolver.openInputStream(uri)?.use { input ->
                    temp.outputStream().use { out -> input.copyTo(out) }
                }
                require(copied != null && temp.length() > 0L) { "无法读取所选备份文件" }
                shelfImportMutex.withLock {
                    backupManager.importArchive(temp, com.example.transfer.ImportMode.REPLACE)
                    libraryRestored()
                }
                _importStatusMessage.value = "已从备份恢复"
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _importStatusMessage.value = e.message ?: "恢复失败"
            } finally {
                runCatching { temp.delete() }
                _restoreBusy.value = false
            }
        }
    }

    private val progress = ReaderProgressBuffer(CoroutineScope(viewModelScope.coroutineContext + Dispatchers.IO)) { p ->
        repository.updateBookProgress(p.bookId, p.chapter, p.offset, p.finished, p.epoch)
        database.bookDao().getBookById(p.bookId)?.let(webDavSync::onLocalBookProgressUpdated)
    }

    init {
        ttsManager.onProgressSync = { checkpoint ->
            syncListeningCheckpoint(checkpoint)
        }
    }

    private fun syncListeningCheckpoint(checkpoint: ListeningCheckpoint) {
        if (prefs.incognitoBrowsingEnabled) return
        if (!checkpoint.bookKey.startsWith("local:")) return
        val bookId = checkpoint.bookKey.removePrefix("local:").toIntOrNull() ?: return
        val logicalChapter = checkpoint.chapterKey.toIntOrNull() ?: return
        val epoch = ContentMutationGate.epoch
        val mappingSnapshot = chapterMapping?.takeIf { lastLoadedBookId == bookId }
        val activeChapter = ttsManager.state.value.chapter
            ?.takeIf { it.bookKey == checkpoint.bookKey && it.chapterKey == checkpoint.chapterKey }
        val isScrollMode = prefs.pageTurnMode == 4
        val charOffset = activeChapter?.paragraphs?.getOrNull(checkpoint.paragraphIndex)?.let { p ->
            p.documentOffset(checkpoint.charStart).coerceAtLeast(0)
        } ?: 0
        viewModelScope.launch(Dispatchers.IO) {
            if (epoch != ContentMutationGate.epoch || prefs.incognitoBrowsingEnabled) return@launch
            val book = database.bookDao().getBookById(bookId) ?: return@launch
            val physicalChapter = mappingSnapshot?.physicalIndexFor(logicalChapter) ?: run {
                val metas = repository.getChaptersMetadataList(bookId)
                if (metas.isEmpty()) logicalChapter
                else ChapterMerger.buildLogicalChapters(metas).physicalIndexFor(logicalChapter)
            }
            val safeOffset = if (isScrollMode) {
                if (book.currentChapterIndex == physicalChapter) book.scrollOffset.coerceAtLeast(0) else 0
            } else {
                charOffset
            }
            val selected = _selectedBook.value?.takeIf { it.id == bookId }
            if (selected != null && selectionEpoch == ContentMutationGate.epoch) {
                progress.submit(selected, physicalChapter, safeOffset, selected.isFinished, checkpoint = true)
            } else {
                repository.updateBookProgress(bookId, physicalChapter, safeOffset, book.isFinished, epoch)
                database.bookDao().getBookById(bookId)?.let(webDavSync::onLocalBookProgressUpdated)
            }
        }
    }

    fun updateProgress(bookId: Int, chapterIndex: Int, scrollOffset: Int, isFinished: Boolean,
        checkpoint: Boolean = false) {
        val selected = _selectedBook.value?.takeIf { it.id == bookId } ?: return
        if (selectionEpoch != ContentMutationGate.epoch) return
        val physical = chapterMapping?.physicalIndexFor(chapterIndex) ?: chapterIndex
        progress.submit(selected, physical, scrollOffset, isFinished, checkpoint)
    }

    // This is an explicit per-item shelf action, not an event from the active reader.
    fun markBookFinished(book: Book) {
        val epoch = ContentMutationGate.epoch
        viewModelScope.launch(Dispatchers.IO) { repository.markBookFinished(book, epoch) }
    }

    internal suspend fun renameShelfBook(book: Book, name: String, epoch: Long) =
        repository.renameShelfBook(book, name, epoch)

    internal suspend fun rebuildTxtCatalog(book: Book, epoch: Long): Int {
        progress.awaitPending(book.id)
        val result = repository.rebuildTxtCatalog(book, epoch)
        if (ttsManager.state.value.chapter?.bookKey == "local:${book.id}") ttsManager.stop()
        if (_selectedBook.value?.id == book.id) selectBook(result.book)
        webDavSync.onAnnotationsChanged()
        return result.count
    }

    /**
     * 删书级联神回：Room 侧漫画主键是源作用域字符串（无法建 Int 外键），
     * 所以在这里显式清理 —— 先删神回记录，再删书（含其封面缓存文件）。
     */
    fun deleteBook(book: Book) {
        viewModelScope.launch {
            repository.deleteBook(book)
        }
    }

    /** 延迟窗口到期（或手动提交）后真正落盘删除；窗口内书籍在 ViewModel 级保持隐藏。 */
    fun scheduleBooksDeletion(books: List<Book>, token: String) {
        pendingBookDeletions.schedule(books, token)
    }

    fun cancelBooksDeletion(token: String) {
        pendingBookDeletions.cancel(token)
    }

    fun commitBooksDeletionNow(token: String) {
        pendingBookDeletions.commitNow(token)
    }

    fun commitAllPendingBookDeletions() {
        pendingBookDeletions.commitAllNow()
    }

    /** 删除前预估这批书占用的磁盘字节（书体/封面/匹配的下载任务文件，含漫画目录递归）。 */
    suspend fun booksDiskBytes(books: List<Book>): Long = repository.booksDiskBytes(books)

    fun deleteReadingRecord(id: Int) {
        viewModelScope.launch {
            repository.deleteReadingRecord(id)
            getApplication<Application>()
                .getSharedPreferences("record_cover_cache", android.content.Context.MODE_PRIVATE)
                .edit()
                .remove(id.toString())
                .apply()
        }
    }

    /** 记录一次完整阅读会话（阅读器可见且前台期间），供日历时段/高峰时段使用。
     *  第七轮第 6.5 条：无痕浏览（受保护分类内阅读）不写入任何统计。 */
    fun addReadingSession(session: ReadingSession) {
        if (session.durationSeconds <= 0) return
        if (isIncognitoReading()) return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                repository.addReadingSession(session)
            }.onFailure {
                android.util.Log.e("MainViewModel", "Error saving reading session", it)
            }
        }
    }

    /** ReaderScreen decides which visible mark (if any) to remove by id. Never
     * treat a different page of this chapter as an existing bookmark. */
    fun addBookmark(bookmark: Bookmark) {
        val mapping = chapterMapping?.takeIf { lastLoadedBookId == bookmark.bookId }
        val physicalIndex = mapping?.physicalIndexFor(bookmark.chapterIndex) ?: bookmark.chapterIndex
        val stored = bookmark.copy(chapterIndex = physicalIndex)
        viewModelScope.launch {
            repository.addBookmark(stored)
            webDavSync.onAnnotationsChanged()
        }
    }

    fun deleteBookmark(id: Int) {
        viewModelScope.launch {
            repository.deleteBookmark(id)
            webDavSync.onAnnotationsChanged()
        }
    }

    fun addHighlight(bookId: Int, chapterIndex: Int, selectedText: String, note: String, colorHex: String,
        start: Int? = null, end: Int? = null, underline: Boolean = false
    ) {
        viewModelScope.launch {
            val physicalIndex = chapterMapping?.physicalIndexFor(chapterIndex) ?: chapterIndex
            repository.addHighlight(
                Highlight(
                    bookId = bookId,
                    chapterIndex = physicalIndex,
                    selectedText = selectedText,
                    note = note,
                    colorHex = colorHex,
                    startOffset = start,
                    endOffset = end,
                    markStyle = if (underline) "underline" else "highlight"
                )
            )
            webDavSync.onAnnotationsChanged()
        }
    }

    fun deleteHighlight(id: Int) {
        viewModelScope.launch {
            repository.deleteHighlight(id)
            webDavSync.onAnnotationsChanged()
        }
    }

    fun addCategory(name: String) {
        categoryUi.action { create(CategoryBoard.SHELF, name) }
    }

    /**
     * 第七轮第 6.1 条：删除分类。"默认"分类不可删除。
     * @return true = 已删除；false = 被拒绝（默认分类不可删除）
     */
    fun deleteCategory(category: com.example.data.CategoryEntity, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = repository.deleteCategory(category, requireUnprotected = _privacyModeEnabled.value)
            onResult(ok)
        }
    }

    /* ── 隐私模式操作（第七轮第 6.3/6.4/6.5 条） ── */

    /** 首次开启：设置 6 位 PIN 并启用。返回 false = PIN 非法。 */
    suspend fun enablePrivacyMode(pin: String): Boolean {
        val ok = withContext(Dispatchers.Default) { privacy.enableWithPin(pin) }
        if (ok) _privacyModeEnabled.value = true
        return ok
    }

    /** 关闭隐私模式（先验证 PIN）。返回 false = PIN 错误。 */
    suspend fun disablePrivacyMode(pin: String): Boolean {
        val ok = withContext(Dispatchers.Default) { privacy.disable(pin) }
        if (ok) {
            _privacyModeEnabled.value = false
            _unlockedCategoryIds.value = emptySet()
            _favoritesUnlocked.value = false
        }
        return ok
    }

    suspend fun verifyPrivacyPin(pin: String): Boolean = withContext(Dispatchers.Default) { privacy.verifyPin(pin) }

    /** 修改 PIN（先验证旧 PIN） */
    suspend fun changePrivacyPin(oldPin: String, newPin: String): Boolean = withContext(Dispatchers.Default) { privacy.changePin(oldPin, newPin) }

    fun protectCategory(categoryId: Int) {
        if (!_privacyModeEnabled.value) return
        viewModelScope.launch { repository.setCategoryProtected(categoryId, true) }
    }

    /** 取消持久保护必须重新验证 PIN；临时解锁不是取消保护的授权。 */
    suspend fun removeCategoryProtection(categoryId: Int, pin: String): Boolean {
        if (!_privacyModeEnabled.value || !verifyPrivacyPin(pin)) return false
        // PIN verification suspends; the privacy mode may have changed in the meantime.
        if (!_privacyModeEnabled.value) return false
        if (!repository.setCategoryProtected(categoryId, false)) return false
        _unlockedCategoryIds.value = _unlockedCategoryIds.value - categoryId
        return true
    }

    /** 进入受保护分类：验证 PIN，成功则本次进程内解锁该分类 */
    suspend fun unlockCategory(categoryId: Int, pin: String): Boolean {
        if (!_privacyModeEnabled.value) return false
        if (!withContext(Dispatchers.Default) { privacy.verifyPin(pin) }) return false
        _unlockedCategoryIds.value = _unlockedCategoryIds.value + categoryId
        return true
    }

    /**
     * 无痕浏览判定（6.5 + 第九轮扩展）：
     * - 全局无痕开关开启 → 一切阅读不计统计；
     * - 否则：隐私模式开启 且 当前书所在分类受保护 → 不计统计。
     * 两种口径都只作用于统计/会话写入，阅读进度保存链路不受影响。
     */
    private fun isIncognitoReading(): Boolean {
        if (_incognitoBrowsingEnabled.value) return true
        if (!_privacyModeEnabled.value) return false
        val book = _selectedBook.value ?: return false
        return book.inaccessible(protectedCategoryNames.value) ||
            book.categoryMemberships.orEmpty().any { it.isProtected }
    }

    /* ── 第九轮：全局无痕浏览开关 ── */

    private val _incognitoBrowsingEnabled = MutableStateFlow(prefs.incognitoBrowsingEnabled)
    val incognitoBrowsingEnabled: StateFlow<Boolean> = _incognitoBrowsingEnabled.asStateFlow()

    init {
        ttsManager.persistHistory = { !incognitoBrowsingEnabled.value }
        ttsManager.redactMedia = { privacyModeEnabled.value || incognitoBrowsingEnabled.value }
        viewModelScope.launch {
            combine(privacyModeEnabled, incognitoBrowsingEnabled) { privacy, incognito -> privacy || incognito }
                .collect { ttsManager.refreshMediaPrivacy() }
        }
    }

    fun setIncognitoBrowsing(enabled: Boolean) {
        _incognitoBrowsingEnabled.value = enabled
        prefs.incognitoBrowsingEnabled = enabled
    }

    /* ── 「我喜欢的」密码保护（与书架受保护分类同一套 PIN） ── */

    private val _favoritesUnlocked = MutableStateFlow(false)
    val favoritesUnlocked = _favoritesUnlocked.asStateFlow()

    suspend fun unlockFavorites(pin: String): Boolean {
        if (!_privacyModeEnabled.value || !verifyPrivacyPin(pin) || !_privacyModeEnabled.value) return false
        _favoritesUnlocked.value = true
        return true
    }

    private val _favoritesProtected = MutableStateFlow(prefs.favoritesProtected)
    val favoritesProtected: StateFlow<Boolean> = _favoritesProtected.asStateFlow()

    internal val customCovers by lazy {
        CustomCoverRepository(application, database) {
            CoverAccess(
                privacyEnabled = privacyModeEnabled.value,
                unlockedCategoryIds = unlockedCategoryIds.value,
                favoritesLocked = privacyModeEnabled.value && favoritesProtected.value && !favoritesUnlocked.value,
                hiddenBookIds = pendingBookDeletions.hiddenSnapshot(),
            )
        }
    }

    internal suspend fun clearAllCustomCovers() {
        customCovers.clearAll()
        coverValidCache.clear()
    }

    fun setFavoritesProtected(enabled: Boolean) {
        if (enabled) {
            favoriteAddQueue.clear()
            favoriteAddJob?.cancel()
            _favoriteAddRequest.value = null
            categoryUi.prompt.value?.takeIf { it.board == CategoryBoard.FAVORITES }?.reply?.complete(null)
        }
        _favoritesUnlocked.value = false
        _favoritesProtected.value = enabled
        prefs.favoritesProtected = enabled
    }

    fun recordTime(seconds: Long, title: String? = null, onlineBook: com.example.source.SearchBook? = null) {
        if (seconds <= 0 || isIncognitoReading()) return
        val epoch = ContentMutationGate.epoch
        val currentBook = if (onlineBook == null) _selectedBook.value else null
        val recordTitle = currentBook?.title ?: title ?: "在线阅读"
        val end = System.currentTimeMillis()
        val bounded = seconds.coerceAtMost(24L * 60 * 60)
        val slices = ReadingTimeSlices.split(end - bounded * 1000, end, bounded)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            readingTimeMutex.lock()
            try {
                if(!repository.addReadingTime(currentBook?.id, recordTitle, slices, epoch, prefs)) return@launch
                for (slice in slices) {
                    val record = if (currentBook != null) database.bookDao().getReadingRecordForBookAndDate(currentBook.id, slice.date)
                        else database.bookDao().getReadingRecordForTitleAndDate(recordTitle, slice.date)
                    if (currentBook != null) com.example.library.ReadingRecordMetadata.remember(getApplication(), currentBook, record?.id)
                    else onlineBook?.let { com.example.library.ReadingRecordMetadata.remember(getApplication(), it, recordId = record?.id) }
                }
                val total = database.bookDao().totalRecordedSeconds() + prefs.legacyUnattributedSeconds
                prefs.totalReadTimeSeconds = total
                for (slice in slices) prefs.setDailyReadTime(slice.date, database.bookDao().recordedSecondsForDate(slice.date))
                _totalReadTimeSeconds.value = total
                val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                _todayReadSeconds.value = database.bookDao().recordedSecondsForDate(today)
                _streakDays.value = prefs.calculateStreak()
            } finally { readingTimeMutex.unlock() }
        }
    }

    private var searchJob: kotlinx.coroutines.Job? = null

    /** Look beyond the three loaded chapters without replacing the reader's search results. */
    internal suspend fun findLocalQuoteChapter(bookId: Int, quote: String): Int? {
        val mapping = chapterMapping?.takeIf { lastLoadedBookId == bookId } ?: return null
        return withContext(Dispatchers.IO) {
            val checked = mutableSetOf<Int>()
            for (term in com.example.comments.HighlightLocator.searchTerms(quote)) {
                var after = -1
                while (true) {
                    ensureActive()
                    val batch = database.bookDao().searchChaptersBatch(bookId, term, after)
                    if (batch.isEmpty()) break
                    for (part in batch) {
                        val index = mapping.logicalIndexOf(part.chapterOrder)
                        if (!checked.add(index)) continue
                        val orders = mapping.logicalToPhysicalOrders[index].asList()
                        val text = if (orders.size == 1) part.content else {
                            val rows = repository.getChaptersByOrders(bookId, orders).associateBy { it.chapterOrder }
                            if (!orders.all { it in rows }) continue
                            mergeChapterParts(mapping.chapters[index], orders.map(rows::getValue)).content
                        }
                        if (com.example.comments.HighlightLocator.findQuoteOffset(text, quote) != null) {
                            return@withContext index
                        }
                    }
                    after = batch.last().chapterOrder
                }
            }
            null
        }
    }

    fun searchFullText(query: String) {
        // 输入框逐字符触发：取消上一轮搜索 + 300ms 防抖，否则"插"的慢结果
        // 会晚于"插图"返回并覆盖结果列表 —— 列表里混进不含完整关键词的条目，
        // 点进去自然没有关键词（用户实测的"检索结果没有关键词"即此因）
        searchJob?.cancel()
        _searchResults.value = emptyList()
        if (query.isBlank()) {
            _isSearching.value = false
            return
        }
        val bookId = _selectedBook.value?.id ?: return
        val token = readerSelectionToken
        val mapping = chapterMapping
        _isSearching.value = true
        searchJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(300)
            try {
                val matches = ArrayList<Chapter>()
                var afterOrder = -1
                var resultCount = 0
                while (resultCount < com.example.data.SearchLocator.MAX_RESULTS) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val batch = database.bookDao().searchChaptersBatch(bookId, query, afterOrder)
                    if (batch.isEmpty()) break
                    // Keep only chapters needed for the result cap.
                    for (chapter in batch) {
                        matches.add(chapter)
                        resultCount += com.example.data.SearchLocator.countOccurrences(
                            chapter.content, query)
                        if (resultCount >= com.example.data.SearchLocator.MAX_RESULTS) break
                    }
                    afterOrder = batch.last().chapterOrder
                }
                val results = com.example.data.SearchLocator.buildResults(matches, query,
                    logicalIndexOf = { order -> mapping?.logicalIndexOf(order) ?: order },
                    logicalTitleOf = { idx -> mapping?.chapters?.getOrNull(idx)?.title })
                // Serialize publication with the next keystroke / book switch on Main.
                withContext(Dispatchers.Main.immediate) {
                    if (token != readerSelectionToken || _selectedBook.value?.id != bookId) return@withContext
                    _searchResults.value = results
                    _isSearching.value = false
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                withContext(Dispatchers.Main.immediate) {
                    if (token != readerSelectionToken || _selectedBook.value?.id != bookId) return@withContext
                    android.util.Log.e("BookImport", "Error searching full text", e)
                    _isSearching.value = false
                }
            }
        }
    }

    override fun onCleared() {
        pendingBookDeletions.commitAllNow()
        ttsManager.release()
        super.onCleared()
    }

}
